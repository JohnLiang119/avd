package com.mattpocock.avd.tvreceiver;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 電視記憶體監控的純邏輯（OpenSpec tv-memory-monitor）：門檻、遲滯、/proc/meminfo 與 dumpsys 解析、JSON。
 *
 * 不引用 android.*，以 JUnit 測試。執行緒與畫面在 {@link MemMonitor}、{@link MemOverlay}。
 */
final class MemLogic {

    private MemLogic() {}

    /** 8765 埠查詢記憶體的開頭標記（design.md D9），與 AVDCAM01 一樣 8 位元組，共用同一個 ServerSocket。 */
    static final byte[] MAGIC = "AVDMEM01".getBytes(StandardCharsets.US_ASCII);

    // ---- 狀態分級（design.md D4；門檻之後好調）----

    static final int GREEN = 0;
    static final int YELLOW = 1;
    static final int RED = 2;

    /** MemAvailable 低於此值為黃。 */
    static final int YELLOW_BELOW_MB = 500;
    /** MemAvailable 低於此值為紅。 */
    static final int RED_BELOW_MB = 300;
    /** 好轉時要比門檻多這麼多才切回。 */
    static final int RECOVER_MARGIN_MB = 30;
    /** 目前狀態至少維持這麼久才能好轉。 */
    static final long MIN_HOLD_MS = 10_000;

    // ---- 輪詢（D3）----

    static final long POLL_NORMAL_MS = 5_000;
    static final long POLL_STREAMING_MS = 10_000;
    static final long POLL_SCREEN_OFF_MS = 30_000;

    // ---- 前幾名（D7）----

    static final long TOP_MIN_INTERVAL_MS = 30_000;
    static final long TOP_TIMEOUT_MS = 10_000;
    static final long TOP_RETRY_AFTER_FAILURE_MS = 10 * 60_000;
    /** AVDMEM01 觸發查詢時最多等多久，讓這次回應帶新結果（tv-memory-overlay-dot D2）。 */
    static final long TOP_JSON_WAIT_MS = 3_000;
    /** 等待畫面明細與 AVDMEM01 的 top 最多幾筆（同一個 App 合併後；3 欄 × 4 列，tv-memory-panel-wide）。 */
    static final int TOP_COUNT = 12;
    /** 解析 dumpsys 時最多保留幾個程序（合併前）。 */
    static final int PARSE_MAX_PROCESSES = 200;

    // ---- 浮窗（D5、D6；只顯示顏色，tv-memory-overlay-dot D1）----

    static final int OVERLAY_INSET_DP = 24;
    /** 綠點直徑。 */
    static final int OVERLAY_DOT_DP = 12;
    /** 黃／紅圓點是綠點的幾倍（同圓心）。 */
    static final float OVERLAY_ALERT_SCALE = 1.2f;
    /** 三種狀態的圓點都是半透明（alpha 0.5），只有顏色不同。 */
    static final int DOT_GREEN = 0x8022C55E;
    static final int DOT_YELLOW = 0x80FACC15;
    static final int DOT_RED = 0x80DC2626;
    static final long SHIFT_INTERVAL_MS = 10 * 60_000;
    static final long OVERLAY_RETRY_MS = 60_000;
    /** 防燒屏的位移順序（dp），都在 ±4 dp 內。 */
    private static final int[][] SHIFTS = {
            {0, 0}, {4, 0}, {4, 4}, {0, 4}, {-4, 4}, {-4, 0}, {-4, -4}, {0, -4}, {4, -4},
    };

    // ---- 紀錄（D8）----

    static final int HISTORY_CAPACITY = 1500;
    static final int HISTORY_REPLY_MINUTES = 60;

    static String levelName(int level) {
        switch (level) {
            case GREEN:
                return "green";
            case YELLOW:
                return "yellow";
            case RED:
                return "red";
            default:
                return "unknown";
        }
    }

    /** 只看門檻、不含遲滯的等級。 */
    static int rawLevel(long availMb) {
        if (availMb < RED_BELOW_MB) return RED;
        if (availMb < YELLOW_BELOW_MB) return YELLOW;
        return GREEN;
    }

    /**
     * 遲滯（D4）：第一筆直接定級；變差立即切換；好轉以「可用量 − RECOVER_MARGIN_MB」定級，
     * 比目前好且目前狀態已維持 MIN_HOLD_MS 才切換（可一次跳到該級）。
     */
    static final class LevelTracker {
        private int level = -1;
        private long sinceMs;

        int level() {
            return level;
        }

        int update(long availMb, long nowMs) {
            int raw = rawLevel(availMb);
            if (level < 0 || raw > level) {
                level = raw;
                sinceMs = nowMs;
            } else if (raw < level && nowMs - sinceMs >= MIN_HOLD_MS) {
                int recovered = rawLevel(availMb - RECOVER_MARGIN_MB);
                if (recovered < level) {
                    level = recovered;
                    sinceMs = nowMs;
                }
            }
            return level;
        }
    }

    static long pollInterval(boolean screenOffOrDreaming, boolean streaming) {
        if (screenOffOrDreaming) return POLL_SCREEN_OFF_MS;
        if (streaming) return POLL_STREAMING_MS;
        return POLL_NORMAL_MS;
    }

    static int shiftCount() {
        return SHIFTS.length;
    }

    /** 圓點顏色：黃、紅各自的顏色，其他（綠或尚未取樣）為綠。 */
    static int overlayDotColor(int level) {
        return level == RED ? DOT_RED : level == YELLOW ? DOT_YELLOW : DOT_GREEN;
    }

    /** 黃／紅圓點的直徑（px）：綠點的 1.2 倍。 */
    static int alertDotPx(int greenPx) {
        return Math.round(greenPx * OVERLAY_ALERT_SCALE);
    }

    /**
     * 浮窗的時間「h:mm」（tv-overlay-clock D1）：12 小時制，不含上午／下午與秒，小時不補零（0:05 →「12:05」）。
     * wallMs 為 System.currentTimeMillis()，offsetMs 為時區偏移（TimeZone.getOffset，含日光節約）。
     */
    static String overlayClock(long wallMs, long offsetMs) {
        int minuteOfDay = (int) Math.floorMod(Math.floorDiv(wallMs + offsetMs, 60_000L), 1440L);
        int hour = minuteOfDay / 60 % 12;
        int minute = minuteOfDay % 60;
        return (hour == 0 ? 12 : hour) + (minute < 10 ? ":0" : ":") + minute;
    }

    /**
     * 浮窗時間左邊的西元日期「2026/12/23」（tv-overlay-date D1）：月、日補零。offsetMs 為時區位移
     * （TimeZone.getOffset，含日光節約）。以 civil-from-days 整數演算法計算，不配置 Calendar
     * （minSdk 21 沒有 java.time）。
     */
    static String overlayDate(long wallMs, long offsetMs) {
        long days = Math.floorDiv(wallMs + offsetMs, 86_400_000L);
        long z = days + 719_468; // 以 0000-03-01 為起點
        long era = Math.floorDiv(z, 146_097);
        long doe = z - era * 146_097; // [0, 146096]
        long yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365; // [0, 399]
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100); // [0, 365]
        long mp = (5 * doy + 2) / 153; // [0, 11]，3 月為 0
        long day = doy - (153 * mp + 2) / 5 + 1;
        long month = mp < 10 ? mp + 3 : mp - 9;
        long year = yoe + era * 400 + (month <= 2 ? 1 : 0);
        return year + (month < 10 ? "/0" : "/") + month + (day < 10 ? "/0" : "/") + day;
    }

    /** 星期的中文單字，索引 0 為星期日（tv-overlay-weekday D1）。 */
    static final String WEEKDAYS = "日一二三四五六";

    /**
     * 浮窗日期後的星期「五」（tv-overlay-weekday D1）：與 {@link #overlayDate} 用同一個日數，換日時一起變。
     * 1970-01-01 為星期四；負的時間（1970 年以前）也正確。不配置 Calendar。
     */
    static char overlayWeekday(long wallMs, long offsetMs) {
        long days = Math.floorDiv(wallMs + offsetMs, 86_400_000L);
        return WEEKDAYS.charAt((int) Math.floorMod(days + 4, 7L));
    }

    /** 浮窗的日期、星期與時間「2026/12/25(五) 8:43」（tv-overlay-weekday D1）。 */
    static String overlayDateTime(long wallMs, long offsetMs) {
        return overlayDate(wallMs, offsetMs) + "(" + overlayWeekday(wallMs, offsetMs) + ") "
                + overlayClock(wallMs, offsetMs);
    }

    static int shiftDx(int index) {
        return SHIFTS[shiftSlot(index)][0];
    }

    static int shiftDy(int index) {
        return SHIFTS[shiftSlot(index)][1];
    }

    private static int shiftSlot(int index) {
        return (index % SHIFTS.length + SHIFTS.length) % SHIFTS.length;
    }

    // ---- /proc/meminfo（D2）----

    static final int MEM_TOTAL = 0;
    static final int MEM_AVAILABLE = 1;
    static final int SWAP_TOTAL = 2;
    static final int SWAP_FREE = 3;
    private static final byte[][] MEMINFO_KEYS = {
            ascii("MemTotal:"), ascii("MemAvailable:"), ascii("SwapTotal:"), ascii("SwapFree:"),
    };

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * 解析 /proc/meminfo 內容（buf 的前 len 位元組），把 MemTotal、MemAvailable、SwapTotal、SwapFree（kB）
     * 依序寫進 out[0..3]，找不到的為 -1；回傳找到幾個。不配置任何物件。
     */
    static int parseMeminfo(byte[] buf, int len, long[] out) {
        for (int k = 0; k < MEMINFO_KEYS.length; k++) out[k] = -1;
        int found = 0;
        int start = 0;
        len = Math.min(len, buf.length);
        while (start < len && found < MEMINFO_KEYS.length) {
            int end = start;
            while (end < len && buf[end] != '\n') end++;
            for (int k = 0; k < MEMINFO_KEYS.length; k++) {
                byte[] key = MEMINFO_KEYS[k];
                if (out[k] < 0 && startsWith(buf, start, end, key)) {
                    long v = parseDigits(buf, start + key.length, end);
                    if (v >= 0) {
                        out[k] = v;
                        found++;
                    }
                    break;
                }
            }
            start = end + 1;
        }
        return found;
    }

    private static boolean startsWith(byte[] buf, int from, int to, byte[] key) {
        if (to - from < key.length) return false;
        for (int i = 0; i < key.length; i++) {
            if (buf[from + i] != key[i]) return false;
        }
        return true;
    }

    /** 略過前導空白後讀連續數字；沒有數字回傳 -1。 */
    private static long parseDigits(byte[] buf, int from, int to) {
        int i = from;
        while (i < to && (buf[i] == ' ' || buf[i] == '\t')) i++;
        long v = 0;
        boolean any = false;
        while (i < to && buf[i] >= '0' && buf[i] <= '9') {
            v = v * 10 + (buf[i] - '0');
            any = true;
            i++;
        }
        return any ? v : -1;
    }

    // ---- dumpsys meminfo「Total PSS by process」（D7）----

    static final class TopEntry {
        final String name;
        /** 保留 kB 精度，合併多個程序時才不會累積捨去誤差。 */
        final long kb;
        final int mb;

        TopEntry(String name, long kb) {
            this.name = name;
            this.kb = kb;
            this.mb = (int) Math.min(Integer.MAX_VALUE, kb / 1024);
        }
    }

    /** 程序名稱 → 所屬套件（MemMonitor 以 PackageManager 解析）。 */
    interface PackageResolver {
        String packageOf(String processName);
    }

    /**
     * 同一個 App 的多個程序合併成一筆（kB 相加），依 MB 由大到小取前 max 筆；名稱為套件名（tv-memory-panel-detail D2）。
     * resolver 為 null 或回傳空值時以冒號前的名稱為套件。同 MB 依第一次出現的順序。
     */
    static List<TopEntry> mergeByPackage(List<TopEntry> entries, PackageResolver resolver, int max) {
        LinkedHashMap<String, Long> sums = new LinkedHashMap<>();
        for (TopEntry e : entries) {
            String pkg = resolver == null ? null : resolver.packageOf(e.name);
            if (pkg == null || pkg.isEmpty()) pkg = packageOf(e.name);
            Long prev = sums.get(pkg);
            sums.put(pkg, (prev == null ? 0L : prev) + e.kb);
        }
        List<TopEntry> out = new ArrayList<>(sums.size());
        for (Map.Entry<String, Long> en : sums.entrySet()) out.add(new TopEntry(en.getKey(), en.getValue()));
        Collections.sort(out, (a, b) -> Long.compare(b.kb, a.kb)); // 穩定排序
        return out.size() > max ? new ArrayList<>(out.subList(0, Math.max(0, max))) : out;
    }

    /** 「com.google.android.gms.persistent」→「com.google.android.gms」；只剩兩段（如 com.foo）時回傳 null。 */
    static String parentName(String name) {
        if (name == null) return null;
        int last = name.lastIndexOf('.');
        if (last <= 0 || name.indexOf('.') == last) return null;
        return name.substring(0, last);
    }

    static final class TopResult {
        final List<TopEntry> entries = new ArrayList<>();
        /** 輸出含「Permission Denial」（沒有 DUMP 或 PACKAGE_USAGE_STATS）。 */
        boolean denied;
        String denialLine;
        /** 「Can't find service」：一般 App 被 SELinux 擋住、找不到該服務（meminfo 屬 system_api_service）。 */
        boolean serviceMissing;
        boolean foundSection;
    }

    /** 檢查權限與服務錯誤；回傳 true 表示 r 已標記錯誤、應停止解析。 */
    private static boolean checkError(String line, TopResult r) {
        if (line.contains("Permission Denial")) {
            r.denied = true;
            r.denialLine = line.trim();
            return true;
        }
        if (line.contains("Can't find service")) {
            r.serviceMissing = true;
            r.denialLine = line.trim();
            return true;
        }
        return false;
    }

    private static final String TOP_HEADER = "Total PSS by process";
    /** 段落內最多讀幾行（避免異常輸出讀不完）。 */
    private static final int TOP_MAX_SECTION_LINES = 1000;

    /**
     * 讀到「Total PSS by process:」段落結束為止，取前 max 名使用者可處理的程序（略過 system_server 與原生程序）。
     * dumpsys 已依 PSS 由大到小排序。
     */
    static TopResult parseTopPss(BufferedReader reader, int max) throws IOException {
        TopResult r = new TopResult();
        String line;
        while ((line = reader.readLine()) != null) {
            if (checkError(line, r)) return r;
            if (line.trim().startsWith(TOP_HEADER)) {
                r.foundSection = true;
                break;
            }
        }
        if (!r.foundSection) return r;
        int lines = 0;
        while ((line = reader.readLine()) != null && lines++ < TOP_MAX_SECTION_LINES) {
            String t = line.trim();
            if (t.isEmpty()) break;
            TopEntry e = parseTopLine(t);
            if (e == null || !isUserProcess(e.name)) continue;
            r.entries.add(e);
            if (r.entries.size() >= max) break;
        }
        return r;
    }

    // ---- dumpsys activity oom 的 lastPss（D7 備援）----

    /** 「    Proc # 0: fore   T /A/TOP  LCM  t: 0 4567:com.hgtv.star/u0a50 (top-activity)」，取程序名稱。 */
    private static final Pattern OOM_PROC = Pattern.compile("^\\s*\\S+ #\\s*\\d+:.*\\s\\d+:([^\\s/]+)/\\S+");
    private static final String LAST_PSS = "lastPss=";
    private static final int OOM_MAX_LINES = 20_000;

    /**
     * meminfo 服務不能用時的備援：讀 `dumpsys activity oom`，每個程序標題列之後的「lastPss=118MB」
     * 是系統定期量測的 PSS（不會觸發重新量測，所以很省，但可能是幾分鐘前的值）。
     * 依 PSS 由大到小取前 max 名使用者可處理的程序。
     */
    static TopResult parseTopOom(BufferedReader reader, int max) throws IOException {
        TopResult r = new TopResult();
        List<TopEntry> all = new ArrayList<>();
        String current = null;
        String line;
        int lines = 0;
        while ((line = reader.readLine()) != null && lines++ < OOM_MAX_LINES) {
            if (checkError(line, r)) return r;
            Matcher m = OOM_PROC.matcher(line);
            if (m.find()) {
                current = m.group(1);
                r.foundSection = true;
                continue;
            }
            int i = line.indexOf(LAST_PSS);
            if (i >= 0 && current != null) {
                long kb = parseSizeKb(line, i + LAST_PSS.length());
                if (kb >= 0 && isUserProcess(current)) all.add(new TopEntry(current, kb));
                current = null;
            }
        }
        Collections.sort(all, (a, b) -> Long.compare(b.kb, a.kb)); // 穩定排序：同大小依原順序
        for (int i = 0; i < all.size() && i < max; i++) r.entries.add(all.get(i));
        return r;
    }

    /** 「118MB」「1.2GB」「850KB」「0.00」（DebugUtils.printSizeValue 的格式，小數點可能是 , ）→ kB；看不懂回傳 -1。 */
    static long parseSizeKb(String s, int from) {
        int i = from, n = s.length();
        StringBuilder num = new StringBuilder();
        while (i < n) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                num.append(c);
            } else if (c == '.' || c == ',') {
                num.append('.');
            } else {
                break;
            }
            i++;
        }
        if (num.length() == 0) return -1;
        double v;
        try {
            v = Double.parseDouble(num.toString());
        } catch (NumberFormatException e) {
            return -1;
        }
        int j = i;
        while (j < n && Character.isLetter(s.charAt(j))) j++;
        switch (s.substring(i, j).toUpperCase(Locale.ROOT)) {
            case "":
            case "B":
                return Math.round(v / 1024);
            case "K":
            case "KB":
                return Math.round(v);
            case "M":
            case "MB":
                return Math.round(v * 1024);
            case "G":
            case "GB":
                return Math.round(v * 1024 * 1024);
            default:
                return -1;
        }
    }

    /** 「118,123K: com.hgtv.star (pid 1234 / activities)」→ (com.hgtv.star, 115)；格式不符回傳 null。 */
    static TopEntry parseTopLine(String t) {
        int k = t.indexOf("K: ");
        if (k <= 0) return null;
        long kb = 0;
        boolean any = false;
        for (int i = 0; i < k; i++) {
            char c = t.charAt(i);
            if (c >= '0' && c <= '9') {
                kb = kb * 10 + (c - '0');
                any = true;
            } else if (c != ',' && c != '.' && c != ' ' && c != '\u00a0' && c != '\u202f' && c != '\'') {
                return null; // 千分位符號依語系可能是 , . 空白 '
            }
        }
        if (!any) return null;
        String rest = t.substring(k + 3);
        int p = rest.indexOf(" (pid ");
        String name = (p >= 0 ? rest.substring(0, p) : rest).trim();
        if (name.isEmpty()) return null;
        return new TopEntry(name, kb);
    }

    /** 使用者看得懂、能處理的程序：略過 system（system_server）與原生程序（名稱以 / 開頭或不含 .）。 */
    static boolean isUserProcess(String name) {
        return name != null && !name.startsWith("/") && name.indexOf('.') > 0;
    }

    /** 「com.netflix.ninja:service」→「com.netflix.ninja」。 */
    static String packageOf(String processName) {
        int c = processName.indexOf(':');
        return c > 0 ? processName.substring(0, c) : processName;
    }

    /**
     * 系統名稱太籠統、使用者看不出是什麼的 App（只用於等待畫面明細；AVDMEM01 不變；tv-memory-label-release D2）。
     * com.google.android.katniss 是 Android TV 的 Google App（遙控器語音搜尋與 Google 助理），系統名稱只有「Google」。
     */
    private static final String[][] PANEL_LABELS = {
            {"com.google.android.katniss", "Google 助理"},
    };

    /**
     * 等待畫面用的名稱：對照表優先，其次 App 名稱，查不到才用完整套件名。不在這裡截字：
     * 由 TextView 依實際繪製寬度在超出欄寬時才以「…」截斷（tv-memory-panel-detail D1）。
     */
    static String panelLabel(String label, String pkg) {
        for (String[] e : PANEL_LABELS) {
            if (e[0].equals(pkg)) return e[1];
        }
        String s = cleanLabel(label);
        return s.isEmpty() ? pkg : s;
    }

    private static String cleanLabel(String label) {
        return label == null ? "" : label.replaceAll("\\s+", " ").trim();
    }

    // ---- 等待畫面的記憶體區塊（tv-memory-panel D2）----

    /** 「充足」「偏低」「不足」；還沒有資料時「—」。 */
    static String levelText(int level) {
        switch (level) {
            case GREEN:
                return "充足";
            case YELLOW:
                return "偏低";
            case RED:
                return "不足";
            default:
                return "—";
        }
    }

    /** 「可用 724 MB（40%）／共 1831 MB」（可用 ÷ 總量）；還沒有資料時「可用 —」。 */
    static String panelAvailLine(int availMb, int totalMb) {
        if (availMb < 0) return "可用 —";
        if (totalMb <= 0) return "可用 " + availMb + " MB";
        return "可用 " + availMb + " MB（" + roundPercent(availMb, totalMb) + "%）／共 " + totalMb + " MB";
    }

    /** 「交換區 95／199 MB（48%）」（已用 ÷ 交換區總量）；沒有交換區時「交換區 無」。 */
    static String panelSwapLine(int usedMb, int totalMb) {
        if (totalMb <= 0) return "交換區 無";
        return "交換區 " + usedMb + "／" + totalMb + " MB（" + roundPercent(usedMb, totalMb) + "%）";
    }

    /** part ÷ whole × 100 四捨五入到整數，限制在 0～100；whole 須大於 0。 */
    static int roundPercent(long part, long whole) {
        long p = Math.round(Math.max(0, part) * 100.0 / whole);
        return (int) Math.min(100, p);
    }

    /**
     * 明細的百分比：佔電視總記憶體（MemTotal）的比例，四捨五入到整數；小於 1%（含 0 MB）顯示「<1%」
     * 而不是「0%」；總量未知時空字串（tv-memory-panel-wide D2）。
     */
    static String panelPercent(int mb, int totalMb) {
        if (totalMb <= 0 || mb < 0) return "";
        if (mb * 100L < totalMb) return "<1%";
        return roundPercent(mb, totalMb) + "%";
    }

    /** 明細右側的數字「144 MB」（名稱與數字分開排版，數字靠右；tv-memory-panel-detail D1）。 */
    static String panelMb(int mb) {
        return mb + " MB";
    }

    // ---- AVDMEM01 的 JSON（D9）----

    /** 回應 AVDMEM01 的一份快照；數值單位 MB，時間為 Unix 秒。 */
    static final class Status {
        int availMb = -1;
        int totalMb = -1;
        int swapTotalMb;
        int swapUsedMb;
        int level = -1;
        boolean lowMemory;
        int thresholdMb = -1;
        String[] topNames = new String[0];
        int[] topMb = new int[0];
        long topAgeSec = -1;
        String topStatus = "notRun";
        /** "meminfo" 或 "oom"（dumpsys activity oom 的 lastPss）；沒有資料時為 null。 */
        String topSource;
        int pollSec;
        boolean overlay;
        boolean dump;
        long tsSec;
        /** 自動清理（tv-auto-clean D4）：總開關、上次時間（Unix 秒，沒有為 -1）、殺掉的套件、可用增加 MB。 */
        boolean autoCleanEnabled = true;
        long autoCleanLastRunTs = -1;
        String[] autoCleanLastKilled = new String[0];
        int autoCleanLastGainMb;
    }

    static String toJson(Status s, MemHistory history, long nowWallMs) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("{\"avail\":").append(s.availMb)
                .append(",\"total\":").append(s.totalMb)
                .append(",\"swapTotal\":").append(s.swapTotalMb)
                .append(",\"swapUsed\":").append(s.swapUsedMb)
                .append(",\"state\":");
        appendString(sb, levelName(s.level));
        sb.append(",\"lowMemory\":").append(s.lowMemory)
                .append(",\"threshold\":").append(s.thresholdMb)
                .append(",\"top\":[");
        int n = Math.min(s.topNames.length, s.topMb.length);
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(',');
            sb.append('[');
            appendString(sb, s.topNames[i]);
            sb.append(',').append(s.topMb[i]).append(']');
        }
        sb.append("],\"topAge\":").append(s.topAgeSec)
                .append(",\"topStatus\":");
        appendString(sb, s.topStatus);
        sb.append(",\"topSource\":");
        appendString(sb, s.topSource);
        sb.append(",\"poll\":").append(s.pollSec)
                .append(",\"overlay\":").append(s.overlay)
                .append(",\"dump\":").append(s.dump)
                .append(",\"ts\":").append(s.tsSec)
                .append(",\"history\":");
        if (history != null) {
            history.appendRecentJson(sb, nowWallMs, HISTORY_REPLY_MINUTES);
        } else {
            sb.append("[]");
        }
        // 新欄位放最後，既有欄位的順序與格式不變
        sb.append(",\"autoClean\":{\"enabled\":").append(s.autoCleanEnabled)
                .append(",\"lastRunTs\":").append(s.autoCleanLastRunTs)
                .append(",\"lastKilled\":[");
        for (int i = 0; i < s.autoCleanLastKilled.length; i++) {
            if (i > 0) sb.append(',');
            appendString(sb, s.autoCleanLastKilled[i]);
        }
        sb.append("],\"lastGainMB\":").append(s.autoCleanLastGainMb).append('}');
        return sb.append('}').toString();
    }

    static void appendString(StringBuilder sb, String v) {
        if (v == null) {
            sb.append("null");
            return;
        }
        sb.append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20 || c == '\u2028' || c == '\u2029') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }
}
