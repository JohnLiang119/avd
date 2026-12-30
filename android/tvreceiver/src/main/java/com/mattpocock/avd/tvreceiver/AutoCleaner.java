package com.mattpocock.avd.tvreceiver;

import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一輪自動清理（OpenSpec tv-auto-clean D2–D4），在一次性執行緒 avd-mem-clean 執行。
 *
 * 只用 {@link ActivityManager#killBackgroundProcesses}：系統只會殺 oom 層級 ≥ SERVICE_ADJ 的程序，
 * 前景、可見、前景服務一定不受影響。不使用 pm clear／disable／uninstall 或 force-stop。
 * 任何一項資訊（程序狀態、使用紀錄、播放中、常駐通知）取不到時保守起見整輪不殺。
 */
final class AutoCleaner {

    private static final String TAG = ReceiverService.TAG;
    /** Settings.Secure.SCREENSAVER_COMPONENTS（hide）。 */
    private static final String SCREENSAVER_COMPONENTS = "screensaver_components";
    private static final long DUMP_TIMEOUT_MS = 10_000;

    /** MemMonitor 提供的環境。 */
    interface Host {
        /** 觸發條件仍成立時回傳 null；否則回傳停止原因（例如「開始串流」）。 */
        String stopReason();

        /** 監控執行緒的 Handler（dumpsys 逾時用）；監控已停止時為 null。 */
        Handler handler();
    }

    private final Context context;
    private final ActivityManager am;
    private final PackageManager pm;
    private final Host host;

    AutoCleaner(Context context, ActivityManager am, Host host) {
        this.context = context;
        this.am = am;
        this.pm = context.getPackageManager();
        this.host = host;
    }

    /** 讀 dumpsys 輸出的解析器。 */
    private interface Parser<T> {
        T parse(BufferedReader r) throws IOException;
    }

    /**
     * 執行一輪。回傳要記錄為「上次自動清理」的結果；資訊取不到、或還沒殺就停止時回傳 null（log 已說明原因）。
     * redForMs 是觸發時紅燈已持續的時間（log 用）。
     */
    CleanLogic.Outcome run(long redForMs, Collection<String> extras) throws IOException, InterruptedException {
        String pre = CleanLogic.prefix(redForMs);

        // 1. 執行中的程序與狀態
        CleanLogic.OomResult oom = dump(CleanLogic::parseOomStates, "activity", "oom");
        if (oom == null || oom.denied || oom.procs.isEmpty()) {
            Log.w(TAG, pre + "取不到程序狀態（dumpsys activity oom"
                    + (oom != null && oom.errorLine != null ? "：" + oom.errorLine : "") + "），保守起見不清理");
            return null;
        }
        LinkedHashMap<String, CleanLogic.AppInfo> apps = new LinkedHashMap<>();
        for (CleanLogic.ProcState p : oom.procs) {
            for (String pkg : packagesOf(p)) {
                CleanLogic.AppInfo a = apps.get(pkg);
                if (a == null) {
                    a = new CleanLogic.AppInfo(pkg);
                    apps.put(pkg, a);
                }
                a.procs++;
                if (p.persistent) a.core = true;
                if (p.isForeground()) a.foreground = true;
                if (!p.isIdle()) a.busy = true;
            }
        }
        // 保護清單內的不必再查（省 binder 呼叫）；其餘查 uid 與 persistent
        for (CleanLogic.AppInfo a : apps.values()) {
            if (CleanLogic.isProtected(a.pkg, extras)) continue;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(a.pkg, 0);
                a.uid = ai.uid;
                if ((ai.flags & ApplicationInfo.FLAG_PERSISTENT) != 0) a.core = true;
            } catch (PackageManager.NameNotFoundException e) {
                a.core = true; // 不是已安裝的 App：視為系統
            }
        }

        // 2. 使用紀錄：60 秒內進過前景、最後使用時間
        if (!hasUsageAccess(context)) {
            Log.w(TAG, pre + "取不到使用紀錄（未授權 PACKAGE_USAGE_STATS），保守起見不清理");
            return null;
        }
        UsageStatsManager usm = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
        long wall = System.currentTimeMillis();
        Set<String> recent = recentForeground(usm, wall);
        Map<String, UsageStats> usage = usm == null ? null
                : usm.queryAndAggregateUsageStats(wall - CleanLogic.USAGE_LOOKBACK_MS, wall);
        if (recent == null || usage == null || usage.isEmpty()) {
            Log.w(TAG, pre + "取不到使用紀錄（UsageStatsManager 沒有資料），保守起見不清理");
            return null;
        }
        for (CleanLogic.AppInfo a : apps.values()) {
            UsageStats s = usage.get(a.pkg);
            a.lastUsed = s == null ? 0 : s.getLastTimeUsed(); // 沒有紀錄視為最久沒用
        }
        Set<String> dynamic = dynamicProtected();

        // 3. 先用便宜的條件篩；沒有候選就不必查播放與通知
        List<List<String>> first = classifyAll(apps, extras, dynamic, recent, null, null);
        if (first.get(CleanLogic.R_CANDIDATE).isEmpty()) {
            Log.i(TAG, CleanLogic.detailLog(first));
            Log.i(TAG, CleanLogic.noCandidateLog(redForMs));
            return new CleanLogic.Outcome(wall, new String[0], 0);
        }
        Set<Integer> playing = dump(CleanLogic::parseAudioPlayers, "audio");
        if (playing == null) {
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio != null && !audio.isMusicActive()) {
                playing = new HashSet<>(); // 看不懂 dumpsys，但確定沒有任何音樂在播
            } else {
                Log.w(TAG, pre + "取不到播放中的 App（dumpsys audio），保守起見不清理");
                return null;
            }
        }
        Set<String> ongoing = dump(CleanLogic::parseOngoingNotifications, "notification");
        if (ongoing == null) {
            Log.w(TAG, pre + "取不到常駐通知（dumpsys notification），保守起見不清理");
            return null;
        }
        List<List<String>> groups = classifyAll(apps, extras, dynamic, recent, playing, ongoing);
        Log.i(TAG, CleanLogic.detailLog(groups));
        List<CleanLogic.AppInfo> candidates = new ArrayList<>();
        for (String pkg : groups.get(CleanLogic.R_CANDIDATE)) candidates.add(apps.get(pkg));
        List<CleanLogic.AppInfo> picked = CleanLogic.pick(candidates, CleanLogic.MAX_KILL_PER_RUN);
        if (picked.isEmpty()) {
            Log.i(TAG, CleanLogic.noCandidateLog(redForMs));
            return new CleanLogic.Outcome(wall, new String[0], 0);
        }

        // 4. 依序殺；每殺一個前確認觸發條件仍成立
        int before = readAvailMb();
        List<String> killed = new ArrayList<>();
        for (CleanLogic.AppInfo a : picked) {
            String stop = host.stopReason();
            if (stop != null) {
                Log.i(TAG, pre + stop + "，停止清理（已殺 " + killed.size() + " 個）");
                break;
            }
            try {
                am.killBackgroundProcesses(a.pkg);
            } catch (SecurityException e) {
                Log.w(TAG, pre + "沒有 KILL_BACKGROUND_PROCESSES 權限：" + e.getMessage());
                break;
            }
            killed.add(a.pkg);
        }
        if (killed.isEmpty()) return null;
        Thread.sleep(CleanLogic.SETTLE_MS);
        int after = readAvailMb();
        Log.i(TAG, CleanLogic.killedLog(redForMs, before, killed, after));
        int gain = before >= 0 && after >= 0 ? after - before : 0;
        return new CleanLogic.Outcome(System.currentTimeMillis(), killed.toArray(new String[0]), gain);
    }

    private static List<List<String>> classifyAll(Map<String, CleanLogic.AppInfo> apps, Collection<String> extras,
                                                  Set<String> dynamic, Set<String> recent, Set<Integer> playing,
                                                  Set<String> ongoing) {
        LinkedHashMap<String, Integer> reasons = new LinkedHashMap<>();
        for (CleanLogic.AppInfo a : apps.values()) {
            reasons.put(a.pkg, CleanLogic.classify(a, extras, dynamic, recent, playing, ongoing));
        }
        return CleanLogic.group(reasons);
    }

    /**
     * 程序所屬的套件：一般 App 用 uid 查（共用 uid 的套件全部算進去），查不到再用程序名稱。
     * 系統 uid（&lt; 10000，例如 1000 有數十個套件）只用程序名稱，反正一律不殺。
     */
    private List<String> packagesOf(CleanLogic.ProcState p) {
        List<String> out = new ArrayList<>(1);
        if (p.uid >= 0 && p.uid % 100_000 >= 10_000) {
            String[] pkgs = pm.getPackagesForUid(p.uid);
            if (pkgs != null) {
                // 共用 uid 時，程序名稱對得上的套件就只算它（避免把沒在執行的套件記成「殺了」）
                String own = MemLogic.packageOf(p.processName);
                for (String s : pkgs) {
                    if (s.equals(own)) return Collections.singletonList(s);
                }
                for (String s : pkgs) out.add(s);
            }
        }
        if (out.isEmpty()) out.add(MemLogic.packageOf(p.processName));
        return out;
    }

    /** 與 UsageStatsService 相同的判斷：AppOps 允許，或 AppOps 為預設且已 pm grant PACKAGE_USAGE_STATS。 */
    @SuppressWarnings("deprecation")
    static boolean hasUsageAccess(Context context) {
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            int mode = ops == null ? AppOpsManager.MODE_DEFAULT
                    : ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.getPackageName());
            if (mode == AppOpsManager.MODE_DEFAULT) {
                return context.checkPermission("android.permission.PACKAGE_USAGE_STATS", Process.myPid(),
                        Process.myUid()) == PackageManager.PERMISSION_GRANTED;
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    /** 最近 60 秒有移到前景或背景事件的套件（離開前景也代表 60 秒內在前景）。取不到回傳 null。 */
    @SuppressWarnings("deprecation")
    private static Set<String> recentForeground(UsageStatsManager usm, long wall) {
        if (usm == null) return null;
        Set<String> out = new HashSet<>();
        UsageEvents events = usm.queryEvents(wall - CleanLogic.RECENT_FOREGROUND_MS, wall);
        if (events == null) return null;
        UsageEvents.Event e = new UsageEvents.Event();
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            int type = e.getEventType();
            if (type == UsageEvents.Event.MOVE_TO_FOREGROUND || type == UsageEvents.Event.MOVE_TO_BACKGROUND) {
                out.add(e.getPackageName());
            }
        }
        return out;
    }

    /** 目前的桌面、輸入法、啟用中的無障礙服務、螢幕保護程式：一律不殺。 */
    private Set<String> dynamicProtected() {
        Set<String> out = new HashSet<>();
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) out.add(ri.activityInfo.packageName);
        } catch (Exception ignored) {
        }
        ContentResolver cr = context.getContentResolver();
        addComponents(out, secure(cr, Settings.Secure.DEFAULT_INPUT_METHOD));
        addComponents(out, secure(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES));
        addComponents(out, secure(cr, SCREENSAVER_COMPONENTS));
        return out;
    }

    private static String secure(ContentResolver cr, String key) {
        try {
            return Settings.Secure.getString(cr, key);
        } catch (Exception e) {
            return null;
        }
    }

    /** 「pkg/cls:pkg2/cls2」或以逗號分隔 → 套件名。 */
    private static void addComponents(Set<String> out, String list) {
        if (list == null) return;
        for (String item : list.split("[:,]")) {
            int slash = item.indexOf('/');
            String pkg = (slash >= 0 ? item.substring(0, slash) : item).trim();
            if (!pkg.isEmpty()) out.add(pkg);
        }
    }

    /** 執行 dumpsys 並解析；超過 10 秒強制結束。輸出看不懂時由解析器回傳 null。 */
    private <T> T dump(Parser<T> parser, String... args) throws IOException {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "/system/bin/dumpsys";
        System.arraycopy(args, 0, cmd, 1, args.length);
        java.lang.Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        Runnable killer = p::destroy;
        Handler h = host.handler();
        if (h != null) h.postDelayed(killer, DUMP_TIMEOUT_MS);
        try {
            p.getOutputStream().close();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                return parser.parse(r);
            }
        } finally {
            if (h != null) h.removeCallbacks(killer);
            p.destroy();
            try {
                p.waitFor();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** 重新讀 /proc/meminfo 的 MemAvailable（MB）；讀不到回傳 -1。 */
    static int readAvailMb() {
        byte[] buf = new byte[4096];
        long[] kb = new long[4];
        try (RandomAccessFile f = new RandomAccessFile("/proc/meminfo", "r")) {
            int n = 0;
            while (n < buf.length) {
                int r = f.read(buf, n, buf.length - n);
                if (r <= 0) break;
                n += r;
            }
            MemLogic.parseMeminfo(buf, n, kb);
            long avail = kb[MemLogic.MEM_AVAILABLE];
            return avail < 0 ? -1 : (int) (avail / 1024);
        } catch (IOException e) {
            return -1;
        }
    }
}
