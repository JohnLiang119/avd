package com.mattpocock.avd.tvreceiver;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 紅燈時自動清理背景 App 的純邏輯（OpenSpec tv-auto-clean），不依賴 Android 框架，可用 JUnit 測試。
 * 實際收集資訊與呼叫 killBackgroundProcesses 在 {@link AutoCleaner}。
 */
final class CleanLogic {

    private CleanLogic() {
    }

    /** 紅燈連續多久才動作。 */
    static final long RED_HOLD_MS = 30_000;
    /** 兩輪之間至少間隔（從上一輪開始算）。 */
    static final long CLEAN_COOLDOWN_MS = 120_000;
    /** 每輪最多殺幾個 App。 */
    static final int MAX_KILL_PER_RUN = 3;
    /** 殺完後等多久再讀 MemAvailable。 */
    static final long SETTLE_MS = 3_000;
    /** 這段時間內進過前景的 App 不殺。 */
    static final long RECENT_FOREGROUND_MS = 60_000;
    /** 最後使用時間查多久以前（沒有紀錄視為最久沒用）。 */
    static final long USAGE_LOOKBACK_MS = 7L * 24 * 60 * 60 * 1000;
    /** 每個 dumpsys 最多讀幾行（避免異常輸出讀不完）。 */
    static final int DUMP_MAX_LINES = 20_000;

    /**
     * 絕對不殺清單（前綴比對；使用者指定，tv-auto-clean）。使用者可再以 SharedPreferences
     * {@code protected_extra} 增加。
     */
    static final String[] NEVER_KILL = {
            // 本機
            "com.mattpocock.avd.tvreceiver",
            "com.mattpocock.primekey",
            // 桌面
            "com.spocky.projengmenu",
            "com.google.android.tvlauncher",
            // 系統與輸入
            "android",
            "com.android.",
            "com.google.android.inputmethod.",
            "com.google.android.gms",
            "com.google.android.gsf",
            // 小米與聯發科
            "com.xiaomi.",
            "com.mediatek.",
            "com.mitv.",
            "xiaomi.tvservice",
            // 使用者常用
            "com.netflix.ninja",
            "org.smarttube.stable",
            "com.js.litv.home",
            "com.hgtv.star",
    };

    /** pkg 是否以清單（內建 NEVER_KILL 與 extras）中任一項開頭。extras 可為 null；空白項目略過。 */
    static boolean isProtected(String pkg, Collection<String> extras) {
        if (pkg == null || pkg.isEmpty()) return true;
        for (String p : NEVER_KILL) {
            if (pkg.startsWith(p)) return true;
        }
        if (extras != null) {
            for (String p : extras) {
                if (p == null) continue;
                String t = p.trim();
                if (!t.isEmpty() && pkg.startsWith(t)) return true;
            }
        }
        return false;
    }

    // ---- 觸發判斷（D1）----

    static final int NOT_RED = 0;
    /** 紅燈未滿 RED_HOLD_MS。 */
    static final int HOLDING = 1;
    static final int SKIP_DISABLED = 2;
    static final int SKIP_SCREEN_OFF = 3;
    static final int SKIP_DREAMING = 4;
    static final int SKIP_STREAMING = 5;
    static final int COOLDOWN = 6;
    /** 上一輪還在執行。 */
    static final int BUSY = 7;
    static final int RUN = 8;

    /**
     * 依序檢查，回傳第一個不成立的原因；全部成立回傳 RUN。redForMs &lt; 0 表示不是紅燈；
     * sinceLastMs 是距上一輪開始的時間（從未執行時傳 Long.MAX_VALUE）。
     */
    static int decide(long redForMs, boolean enabled, boolean screenOff, boolean dreaming, boolean streaming,
                      long sinceLastMs, boolean running) {
        if (redForMs < 0) return NOT_RED;
        if (redForMs < RED_HOLD_MS) return HOLDING;
        if (!enabled) return SKIP_DISABLED;
        if (screenOff) return SKIP_SCREEN_OFF;
        if (dreaming) return SKIP_DREAMING;
        if (streaming) return SKIP_STREAMING;
        if (sinceLastMs < CLEAN_COOLDOWN_MS) return COOLDOWN;
        if (running) return BUSY;
        return RUN;
    }

    /** 需要記 log 的略過原因；其他結果回傳 null。 */
    static String skipText(int decision) {
        switch (decision) {
            case SKIP_DISABLED:
                return "總開關關閉，略過";
            case SKIP_SCREEN_OFF:
                return "螢幕關閉，略過";
            case SKIP_DREAMING:
                return "螢幕保護程式中，略過";
            case SKIP_STREAMING:
                return "串流中，略過";
            default:
                return null;
        }
    }

    // ---- dumpsys activity oom 的程序狀態（D2）----

    /** 一個程序在 oom 清單的狀態。 */
    static final class ProcState {
        final String processName;
        /** 由 oom 列的 uid（1000、u0a50、u0a50i3）換算的 App uid；看不懂為 -1。 */
        final int uid;
        /** fore、vis、prcp、svc、cch… */
        final String adj;
        /** 'A'（有前景 Activity）、'S'（前景服務）或 ' '。 */
        final char fg;
        /** TOP、FGS、SVC、CEM… */
        final String procState;
        /** 標題是 PERS（persistent）。 */
        final boolean persistent;

        ProcState(String processName, int uid, String adj, char fg, String procState, boolean persistent) {
            this.processName = processName;
            this.uid = uid;
            this.adj = adj;
            this.fg = fg;
            this.procState = procState;
            this.persistent = persistent;
        }

        /** 前景：oom 層級 fore、有前景 Activity，或程序狀態為 TOP。 */
        boolean isForeground() {
            return "fore".equals(adj) || fg == 'A' || "TOP".equals(procState) || "BTOP".equals(procState);
        }

        /**
         * 閒置（可清）：只放在快取／上一個 App／桌面層級，沒有前景標記，程序狀態也是快取類。
         * 其餘（前景、可見、前景服務、執行中的服務、正在收廣播、備份、persistent、看不懂的格式）一律視為在做事。
         * 執行中的服務被殺後會被系統自動重啟（START_STICKY），釋放不了記憶體，所以也不殺。
         */
        boolean isIdle() {
            if (persistent || fg != ' ') return false;
            if (!IDLE_ADJ.contains(adj)) return false;
            return IDLE_PROC_STATES.contains(procState);
        }
    }

    private static final Set<String> IDLE_ADJ = new HashSet<>(java.util.Arrays.asList("cch", "prev", "home"));
    private static final Set<String> IDLE_PROC_STATES = new HashSet<>(java.util.Arrays.asList(
            "HOME", "LAST", "CAC", "CACC", "CRE", "CEM", "NONE"));

    /**
     * 「    Proc #12: cch+ 5 B/ /CEM  trm: 0 2345:com.netflix.ninja/u0a61 (cch-act)」：
     * 1 標題（Proc／PERS）、2 oom 層級、3 前景標記、4 程序狀態、5 程序名稱、6 uid。
     * 層級後可能是「+ 5」「+15」，排程群組可能是一個字母加空白。
     */
    private static final Pattern OOM_STATE = Pattern.compile(
            "^\\s*(\\S+) #\\s*\\d+:\\s*([a-z]+)[^/]*/(.)/([A-Z]+)\\s.*\\s\\d+:([^\\s/]+)/(\\S+)");

    /** oom 解析結果。 */
    static final class OomResult {
        final List<ProcState> procs = new ArrayList<>();
        boolean denied;
        String errorLine;
    }

    /**
     * 讀 dumpsys activity oom，取每個程序的狀態。有「Permission Denial」或「Can't find service」時標記
     * denied 並停止。程序列格式看不懂時略過該列（之後找不到程序就視為取不到）。
     */
    static OomResult parseOomStates(BufferedReader reader) throws IOException {
        OomResult r = new OomResult();
        String line;
        int lines = 0;
        while ((line = reader.readLine()) != null && lines++ < DUMP_MAX_LINES) {
            if (line.contains("Permission Denial") || line.contains("Can't find service")) {
                r.denied = true;
                r.errorLine = line.trim();
                return r;
            }
            Matcher m = OOM_STATE.matcher(line);
            if (!m.find()) continue;
            r.procs.add(new ProcState(m.group(5), parseUid(m.group(6)), m.group(2), m.group(3).charAt(0),
                    m.group(4), "PERS".equals(m.group(1))));
        }
        return r;
    }

    /**
     * ProcessRecord.toShortString 的 uid：「1000」→ 1000；「u0a50」→ 10050；「u10a3」→ 1010003；
     * 「u0a50i3」（isolated）→ 10050（App 本身的 uid）；「u0s1000」→ 1000。看不懂回傳 -1。
     */
    static int parseUid(String s) {
        if (s == null || s.isEmpty()) return -1;
        try {
            if (Character.isDigit(s.charAt(0))) return Integer.parseInt(s);
            if (s.charAt(0) != 'u') return -1;
            int i = 1;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            if (i == 1 || i >= s.length()) return -1;
            int user = Integer.parseInt(s.substring(1, i));
            char kind = s.charAt(i);
            int j = i + 1;
            while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
            if (j == i + 1) return -1;
            int n = Integer.parseInt(s.substring(i + 1, j));
            if (kind == 'a') return user * 100_000 + 10_000 + n;
            if (kind == 's') return user * 100_000 + n;
            return -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---- dumpsys audio 的播放中程序（D2）----

    /**
     * 讀 dumpsys audio 的「players:」段落，回傳狀態為 started 的 uid。
     * 段落格式：「  ID:15 -- type:android.media.AudioTrack -- u/pid:10050/4567 -- state:started -- attr:…」
     * （舊格式「AudioPlaybackConfiguration piid:15 … u/pid:10050/4567 state:started …」也可）。
     * 權限不足或找不到段落回傳 null（取不到）。
     */
    static Set<Integer> parseAudioPlayers(BufferedReader reader) throws IOException {
        Set<Integer> uids = new HashSet<>();
        boolean inSection = false;
        boolean found = false;
        String line;
        int lines = 0;
        while ((line = reader.readLine()) != null && lines++ < DUMP_MAX_LINES) {
            if (line.contains("Permission Denial") || line.contains("Can't find service")) return null;
            String t = line.trim();
            if (!inSection) {
                if (!found && t.equals("players:")) {
                    inSection = true;
                    found = true;
                }
                continue;
            }
            int u = line.indexOf("u/pid:");
            if (u < 0) break; // 段落結束（空行或下一個標題）
            int slash = line.indexOf('/', u + 6);
            int st = line.indexOf("state:", u);
            if (slash < 0 || st < 0) return null; // 看不懂的格式
            int uid;
            try {
                uid = Integer.parseInt(line.substring(u + 6, slash).trim());
            } catch (NumberFormatException e) {
                return null;
            }
            int end = st + 6;
            while (end < line.length() && !Character.isWhitespace(line.charAt(end))) end++;
            if ("started".equals(line.substring(st + 6, end))) uids.add(uid);
        }
        return found ? uids : null;
    }

    // ---- dumpsys notification 的常駐通知（D2）----

    /** FLAG_ONGOING_EVENT | FLAG_NO_CLEAR | FLAG_FOREGROUND_SERVICE。 */
    static final int ONGOING_FLAGS = 0x02 | 0x20 | 0x40;

    /**
     * 讀 dumpsys notification，回傳有常駐通知的套件。只看「NotificationRecord(」列的 pkg= 與最後一個 flags=0x。
     * 必須看到「Current Notification Manager state」（沒有任何通知時不會印 Notification List）；
     * 權限不足或沒看到回傳 null（取不到）。
     */
    static Set<String> parseOngoingNotifications(BufferedReader reader) throws IOException {
        Set<String> pkgs = new HashSet<>();
        boolean found = false;
        String line;
        int lines = 0;
        while ((line = reader.readLine()) != null && lines++ < DUMP_MAX_LINES) {
            if (line.contains("Permission Denial") || line.contains("Can't find service")) return null;
            if (!found && line.contains("Current Notification Manager state")) found = true;
            int rec = line.indexOf("NotificationRecord(");
            if (rec < 0) continue;
            int p = line.indexOf("pkg=", rec);
            int f = line.lastIndexOf(" flags=0x");
            if (p < 0 || f < 0) return null; // 看不懂的格式
            int pe = p + 4;
            while (pe < line.length() && !Character.isWhitespace(line.charAt(pe))) pe++;
            int fs = f + 9;
            int fe = fs;
            while (fe < line.length() && Character.digit(line.charAt(fe), 16) >= 0) fe++;
            if (fe == fs) return null;
            long flags;
            try {
                flags = Long.parseLong(line.substring(fs, fe), 16);
            } catch (NumberFormatException e) {
                return null;
            }
            if ((flags & ONGOING_FLAGS) != 0) pkgs.add(line.substring(p + 4, pe));
        }
        return found ? pkgs : null;
    }

    // ---- 候選（D3）----

    /** 一個執行中的 App（同套件的程序合併）。 */
    static final class AppInfo {
        final String pkg;
        /** ApplicationInfo.uid；查不到為 -1。 */
        int uid = -1;
        /** uid &lt; 10000、FLAG_PERSISTENT、有 persistent 程序，或不是已安裝的 App。 */
        boolean core;
        boolean foreground;
        /** 有任何程序不是閒置。 */
        boolean busy;
        /** 最後使用時間（UsageStats；沒有紀錄為 0）。 */
        long lastUsed;
        /** 執行中的程序數。 */
        int procs;

        AppInfo(String pkg) {
            this.pkg = pkg;
        }
    }

    static final int R_PROTECTED = 0;
    static final int R_CORE = 1;
    static final int R_FOREGROUND = 2;
    static final int R_BUSY = 3;
    static final int R_PLAYING = 4;
    static final int R_ONGOING = 5;
    static final int R_CANDIDATE = 6;
    static final String[] REASON_TEXT = {"保護", "系統", "前景", "執行中", "播放中", "常駐通知", "可清"};

    /**
     * 一個 App 的分類（依序：保護、系統、前景、執行中、播放中、常駐通知，第一個成立的就是原因）。
     * playingUids／ongoing 為 null 表示還沒查（先不以這兩項排除）。
     */
    static int classify(AppInfo a, Collection<String> extras, Set<String> dynamicProtected,
                        Set<String> recentForeground, Set<Integer> playingUids, Set<String> ongoing) {
        if (isProtected(a.pkg, extras) || dynamicProtected != null && dynamicProtected.contains(a.pkg)) {
            return R_PROTECTED;
        }
        if (a.core || a.uid < 0 || a.uid % 100_000 < 10_000) return R_CORE;
        if (a.foreground || recentForeground != null && recentForeground.contains(a.pkg)) return R_FOREGROUND;
        if (a.busy) return R_BUSY;
        if (playingUids != null && (playingUids.contains(a.uid) || containsAppId(playingUids, a.uid))) {
            return R_PLAYING;
        }
        if (ongoing != null && ongoing.contains(a.pkg)) return R_ONGOING;
        return R_CANDIDATE;
    }

    private static boolean containsAppId(Set<Integer> uids, int uid) {
        int appId = uid % 100_000;
        for (int u : uids) {
            if (u % 100_000 == appId) return true;
        }
        return false;
    }

    /** 依最後使用時間由舊到新（同時間依套件名），取前 max 個。 */
    static List<AppInfo> pick(List<AppInfo> candidates, int max) {
        List<AppInfo> sorted = new ArrayList<>(candidates);
        Collections.sort(sorted, (a, b) -> {
            int c = Long.compare(a.lastUsed, b.lastUsed);
            return c != 0 ? c : a.pkg.compareTo(b.pkg);
        });
        return sorted.size() > max ? new ArrayList<>(sorted.subList(0, Math.max(0, max))) : sorted;
    }

    /** 把 App 依分類分組（保持輸入順序）。 */
    static List<List<String>> group(Map<String, Integer> reasons) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < REASON_TEXT.length; i++) out.add(new ArrayList<>());
        for (Map.Entry<String, Integer> e : reasons.entrySet()) out.get(e.getValue()).add(e.getKey());
        return out;
    }

    /** 一輪的結果（不可變）：完成時間（System.currentTimeMillis）、依序殺掉的套件、可用增加的 MB。 */
    static final class Outcome {
        final long wallMs;
        final String[] killed;
        final int gainMb;

        Outcome(long wallMs, String[] killed, int gainMb) {
            this.wallMs = wallMs;
            this.killed = killed;
            this.gainMb = gainMb;
        }
    }

    // ---- 文字（D4）----

    /** 「自動清理：紅燈持續 NN 秒，」 */
    static String prefix(long redForMs) {
        return "自動清理：紅燈持續 " + Math.max(0, redForMs / 1000) + " 秒，";
    }

    /** 「自動清理：紅燈持續 35 秒，可用 260M → 殺了 A、B、C（依序），3 秒後可用 410M，已回到 ≥ 300M」 */
    static String killedLog(long redForMs, int beforeMb, List<String> killed, int afterMb) {
        StringBuilder sb = new StringBuilder(prefix(redForMs)).append("可用 ").append(beforeMb).append("M → 殺了 ");
        for (int i = 0; i < killed.size(); i++) sb.append(i > 0 ? "、" : "").append(killed.get(i));
        sb.append("（依序），").append(SETTLE_MS / 1000).append(" 秒後可用 ");
        if (afterMb < 0) return sb.append("（讀不到）").toString();
        sb.append(afterMb).append('M');
        if (afterMb >= MemLogic.RED_BELOW_MB) {
            sb.append("，已回到 ≥ ").append(MemLogic.RED_BELOW_MB).append('M');
        } else {
            sb.append("，仍低於 ").append(MemLogic.RED_BELOW_MB).append("M，")
                    .append(CLEAN_COOLDOWN_MS / 1000).append(" 秒後再評估");
        }
        return sb.toString();
    }

    static String noCandidateLog(long redForMs) {
        return prefix(redForMs) + "沒有可清的背景 App";
    }

    /** 明細：「自動清理明細：執行中的 App 18 個；保護 9、系統 3、前景 1、執行中 2（a、b）…；可清 3」。 */
    static String detailLog(List<List<String>> groups) {
        int total = 0;
        for (List<String> g : groups) total += g.size();
        StringBuilder sb = new StringBuilder("自動清理明細：執行中的 App ").append(total).append(" 個；");
        for (int i = 0; i < groups.size(); i++) {
            List<String> g = groups.get(i);
            sb.append(i > 0 ? (i == R_CANDIDATE ? "；" : "、") : "").append(REASON_TEXT[i]).append(' ').append(g.size());
            // 保護與系統只記數量（多半是系統套件）；其餘列出名稱方便實機對照
            if (i >= R_FOREGROUND && !g.isEmpty()) {
                sb.append('（');
                int n = Math.min(g.size(), 8);
                for (int j = 0; j < n; j++) sb.append(j > 0 ? "、" : "").append(g.get(j));
                if (g.size() > n) sb.append("…");
                sb.append('）');
            }
        }
        return sb.toString();
    }

    /**
     * 等待畫面的一行：「上次自動清理：15:07 殺 2 個，+312M」；沒有可清時「上次自動清理：15:07 沒有可清的 App」。
     * wallMs &lt;= 0（還沒執行過）回傳空字串。時間為 24 小時制。
     */
    static String panelLine(long wallMs, long offsetMs, int killed, int gainMb) {
        if (wallMs <= 0) return "";
        int minuteOfDay = (int) Math.floorMod(Math.floorDiv(wallMs + offsetMs, 60_000L), 1440L);
        int h = minuteOfDay / 60;
        int m = minuteOfDay % 60;
        String time = (h < 10 ? "0" : "") + h + (m < 10 ? ":0" : ":") + m;
        if (killed <= 0) return "上次自動清理：" + time + " 沒有可清的 App";
        return "上次自動清理：" + time + " 殺 " + killed + " 個，" + (gainMb >= 0 ? "+" : "") + gainMb + "M";
    }
}
