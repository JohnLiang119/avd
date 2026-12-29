package com.mattpocock.avd.tvreceiver;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 浮窗 CPU 使用率的取樣（OpenSpec tv-overlay-cpu D2～D5）。依序嘗試 /proc/stat、dumpsys cpuinfo、核心閒置統計，
 * 使用第一個可用的來源。{@link #poll()} 與 {@link #reset()} 只在監控執行緒呼叫；dumpsys 在一次性執行緒執行。
 */
final class CpuSampler {

    interface Host {
        /** 監控執行緒的 Handler（dumpsys 逾時用）；監控已停止時為 null。 */
        Handler handler();

        /** dumpsys 有了第一個結果（或確定不可用）：請監控執行緒盡快再輪詢一次。由 avd-mem-cpu 執行緒呼叫。 */
        void cpuResultReady();
    }

    private static final String TAG = ReceiverService.TAG;
    private static final String PERMISSION_DUMP = "android.permission.DUMP";
    private static final String CPU_DIR = "/sys/devices/system/cpu";
    /** 距離上次取樣不到這麼久的輪詢直接回傳上次的值（D2）。 */
    static final long MIN_INTERVAL_MS = 4_000;
    /** 所有來源都不可用時，隔多久重新嘗試。 */
    static final long REPROBE_MS = 5 * 60_000L;
    static final long DUMP_TIMEOUT_MS = 10_000;
    /** dumpsys 的結果超過這麼久沒有更新（程序卡住）就不顯示。 */
    static final long DUMP_STALE_MS = 30_000;
    private static final int SRC_UNKNOWN = 0;
    private static final int SRC_PROC_STAT = 1;
    private static final int SRC_DUMPSYS = 2;
    private static final int SRC_IDLE = 3;
    private static final int SRC_NONE = 4;
    /** 來源剛失效，請重新選擇。 */
    private static final int RETRY = -2;

    private final Context context;
    private final Host host;

    private int source = SRC_UNKNOWN;
    private long reprobeAtMs;
    private long lastSampleMs = -MIN_INTERVAL_MS;
    private int lastValue = CpuUsage.NONE;
    private String lastLog;
    /** 排在使用中來源之前的來源為什麼不能用（寫進 log）。 */
    private String skipped = "";

    // ---- /proc/stat ----
    private final long[] stat = new long[2];
    private long prevBusy;
    private long prevTotal;
    private boolean havePrev;

    // ---- dumpsys cpuinfo ----
    private static final class DumpResult {
        final CpuUsage.Dump dump;
        final long atMs;

        DumpResult(CpuUsage.Dump dump, long atMs) {
            this.dump = dump;
            this.atMs = atMs;
        }
    }

    private final AtomicBoolean dumpRunning = new AtomicBoolean();
    private volatile DumpResult dumpResult;
    /** dumpsys 確定不可用的原因；還沒確定為 null。 */
    private String dumpBlocked;
    private boolean dumpLogged;

    // ---- 核心閒置統計 ----
    /** [核心][閒置狀態] 的 time 與 usage 檔；沒有為 null。 */
    private File[][] idleTimeFiles;
    private File[][] idleUsageFiles;
    /** 最近幾次取樣與核心確認（CpuUsage.IdleWindow）；沒有為 null。 */
    private CpuUsage.IdleWindow idleWindow;
    /** 讀檔用的暫存：各核心的閒置時間、進入次數、是否讀得到。 */
    private long[] readIdleUs;
    private long[] readEntries;
    private boolean[] readOk;
    /** 連續幾次取樣算不出數值（沒有任何核心的計數在變動）。 */
    private int idleEmpty;
    private static final int IDLE_EMPTY_LOG = 6;
    private final byte[] buf = new byte[32];

    CpuSampler(Context context, Host host) {
        this.context = context;
        this.host = host;
    }

    /** 取樣重新開始（螢幕重新亮起等）：清掉基準，下一次相減才有值；原本都不可用的話立刻重新嘗試。 */
    void reset() {
        havePrev = false;
        if (idleWindow != null) idleWindow.clear();
        dumpResult = null;
        lastValue = CpuUsage.NONE;
        lastSampleMs = -MIN_INTERVAL_MS;
        reprobeAtMs = 0;
    }

    /** 整機 CPU 使用率 0～100；讀不到或還沒有兩次取樣可以相減時為 {@link CpuUsage#NONE}。 */
    int poll() {
        long now = SystemClock.elapsedRealtime();
        for (int pass = 0; pass < 4; pass++) {
            int v;
            switch (source) {
                case SRC_UNKNOWN:
                    probe(now);
                    continue;
                case SRC_PROC_STAT:
                    v = pollProcStat(now);
                    break;
                case SRC_DUMPSYS:
                    v = pollDumpsys(now);
                    break;
                case SRC_IDLE:
                    v = pollIdle(now);
                    break;
                default:
                    if (now < reprobeAtMs) return CpuUsage.NONE;
                    dumpBlocked = null;
                    source = SRC_UNKNOWN;
                    continue;
            }
            if (v != RETRY) return v;
        }
        return CpuUsage.NONE;
    }

    /** 選第一個可用的來源，並取好基準。 */
    private void probe(long now) {
        lastValue = CpuUsage.NONE;
        StringBuilder why = new StringBuilder("/proc/stat 讀不到");
        if (readProcStat()) {
            prevBusy = stat[CpuUsage.STAT_BUSY];
            prevTotal = stat[CpuUsage.STAT_TOTAL];
            havePrev = true;
            lastSampleMs = now;
            source = SRC_PROC_STAT;
            log("來源 /proc/stat");
            return;
        }
        if (dumpBlocked == null && !hasDumpPermission()) dumpBlocked = "沒有 DUMP 權限";
        if (dumpBlocked == null) {
            skipped = why.toString();
            dumpResult = null;
            dumpLogged = false;
            source = SRC_DUMPSYS; // 有結果時才記 log
            return;
        }
        why.append("；dumpsys cpuinfo：").append(dumpBlocked);
        if (initIdle(now)) {
            source = SRC_IDLE;
            log("來源 核心閒置統計（" + idleTimeFiles.length + " 核心，估計值；" + why + "）");
            return;
        }
        why.append("；沒有核心閒置統計");
        source = SRC_NONE;
        reprobeAtMs = now + REPROBE_MS;
        log("讀不到，不顯示（" + why + "）");
    }

    private void log(String msg) {
        if (msg.equals(lastLog)) return;
        lastLog = msg;
        Log.i(TAG, "浮窗 CPU：" + msg);
    }

    // ---- /proc/stat（D5）----

    private int pollProcStat(long now) {
        if (now - lastSampleMs < MIN_INTERVAL_MS) return lastValue;
        if (!readProcStat()) {
            havePrev = false;
            source = SRC_UNKNOWN;
            return RETRY;
        }
        long busy = stat[CpuUsage.STAT_BUSY];
        long total = stat[CpuUsage.STAT_TOTAL];
        int v = havePrev ? CpuUsage.percent(busy - prevBusy, total - prevTotal) : CpuUsage.NONE;
        prevBusy = busy;
        prevTotal = total;
        havePrev = true;
        lastSampleMs = now;
        lastValue = v;
        return v;
    }

    private boolean readProcStat() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/stat"), 512)) {
            return CpuUsage.parseProcStat(r.readLine(), stat);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    // ---- dumpsys cpuinfo（D3）----

    private int pollDumpsys(long now) {
        DumpResult r = dumpResult;
        if (r != null && r.dump.error != null) {
            dumpBlocked = r.dump.error;
            dumpResult = null;
            source = SRC_UNKNOWN;
            return RETRY;
        }
        // 給下一次輪詢用；同時只有一個，剛拿到結果時不重複查
        if (r == null || now - r.atMs >= MIN_INTERVAL_MS) startDump(now);
        if (r == null) return CpuUsage.NONE;
        if (!dumpLogged) {
            dumpLogged = true;
            String window = r.dump.toAgoMs < 0 ? "" : "；這次的區間長 " + (r.dump.fromAgoMs - r.dump.toAgoMs) / 1000
                    + " 秒、" + r.dump.toAgoMs / 1000 + " 秒前結束";
            log("來源 dumpsys cpuinfo（系統兩次取樣之間的平均，不是即時值" + window + "；" + skipped + "）");
        }
        long age = now - r.atMs;
        if (age > DUMP_STALE_MS) return CpuUsage.NONE;
        if (r.dump.toAgoMs >= 0 && r.dump.toAgoMs + age > CpuUsage.DUMP_MAX_AGE_MS) return CpuUsage.NONE;
        return r.dump.percent;
    }

    private void startDump(long now) {
        if (!dumpRunning.compareAndSet(false, true)) return;
        try {
            new Thread(this::runDump, "avd-mem-cpu").start();
        } catch (Throwable t) {
            dumpRunning.set(false);
            CpuUsage.Dump d = new CpuUsage.Dump();
            d.error = "無法啟動執行緒：" + t;
            dumpResult = new DumpResult(d, now);
        }
    }

    /** 只在 avd-mem-cpu 執行。 */
    private void runDump() {
        CpuUsage.Dump d;
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            d = dumpsysCpuinfo();
        } catch (Exception e) {
            d = new CpuUsage.Dump();
            d.error = "執行失敗：" + e;
        }
        boolean notify = dumpResult == null || d.error != null;
        dumpResult = new DumpResult(d, SystemClock.elapsedRealtime());
        dumpRunning.set(false);
        if (notify) host.cpuResultReady();
    }

    /** 執行 dumpsys cpuinfo 並解析；超過 DUMP_TIMEOUT_MS 強制結束。 */
    private CpuUsage.Dump dumpsysCpuinfo() throws IOException {
        java.lang.Process p = new ProcessBuilder("/system/bin/dumpsys", "cpuinfo").redirectErrorStream(true).start();
        Runnable killer = p::destroy;
        Handler h = host.handler();
        if (h != null) h.postDelayed(killer, DUMP_TIMEOUT_MS);
        try {
            p.getOutputStream().close();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                return CpuUsage.parseDumpsysCpuinfo(r);
            }
        } finally {
            if (h != null) h.removeCallbacks(killer);
            p.destroy();
            try {
                p.waitFor();
            } catch (InterruptedException ignored) {
            }
        }
    }

    private boolean hasDumpPermission() {
        try {
            return context.checkPermission(PERMISSION_DUMP, Process.myPid(), Process.myUid())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- 核心閒置統計（D4）----

    /** 找出各核心的閒置狀態檔並取第一次取樣；沒有任何核心讀得到回傳 false。 */
    private boolean initIdle(long now) {
        idleTimeFiles = null;
        ArrayList<Integer> cpus = numbered(new File(CPU_DIR).list(), "cpu");
        ArrayList<File[]> times = new ArrayList<>();
        ArrayList<File[]> usages = new ArrayList<>();
        for (int cpu : cpus) {
            File dir = new File(CPU_DIR, "cpu" + cpu + "/cpuidle");
            ArrayList<Integer> states = numbered(dir.list(), "state");
            if (states.isEmpty()) continue;
            File[] t = new File[states.size()];
            File[] u = new File[states.size()];
            for (int s = 0; s < t.length; s++) {
                File state = new File(dir, "state" + states.get(s));
                t[s] = new File(state, "time");
                u[s] = new File(state, "usage");
            }
            times.add(t);
            usages.add(u);
        }
        int n = times.size();
        if (n == 0) return false;
        idleTimeFiles = times.toArray(new File[0][]);
        idleUsageFiles = usages.toArray(new File[0][]);
        idleWindow = new CpuUsage.IdleWindow(n);
        readIdleUs = new long[n];
        readEntries = new long[n];
        readOk = new boolean[n];
        idleEmpty = 0;
        if (!readIdle()) {
            idleTimeFiles = null;
            return false;
        }
        idleWindow.add(SystemClock.elapsedRealtimeNanos() / 1000, readIdleUs, readEntries, readOk);
        lastSampleMs = now;
        return true;
    }

    /** names 裡「prefix＋數字」的數字，由小到大。 */
    private static ArrayList<Integer> numbered(String[] names, String prefix) {
        ArrayList<Integer> out = new ArrayList<>();
        if (names == null) return out;
        for (String name : names) {
            if (!name.startsWith(prefix) || name.length() == prefix.length()) continue;
            try {
                out.add(Integer.parseInt(name.substring(prefix.length())));
            } catch (NumberFormatException ignored) {
                // cpufreq、cpuidle 等其他目錄
            }
        }
        Collections.sort(out);
        return out;
    }

    private int pollIdle(long now) {
        if (idleTimeFiles == null) {
            source = SRC_UNKNOWN;
            return RETRY;
        }
        if (idleWindow.count() > 0 && now - lastSampleMs < MIN_INTERVAL_MS) return lastValue;
        if (!readIdle()) {
            idleTimeFiles = null;
            source = SRC_UNKNOWN;
            return RETRY;
        }
        lastSampleMs = now;
        int v = idleWindow.add(SystemClock.elapsedRealtimeNanos() / 1000, readIdleUs, readEntries, readOk);
        if (idleWindow.count() >= 2) {
            if (v != CpuUsage.NONE) {
                idleEmpty = 0;
            } else if (++idleEmpty == IDLE_EMPTY_LOG) {
                log("核心閒置統計的計數沒有變動，算不出使用率，不顯示");
            }
        }
        lastValue = v;
        return v;
    }

    /** 讀各核心所有閒置狀態的 time 與 usage 總和；沒有任何核心讀得到回傳 false。 */
    private boolean readIdle() {
        boolean any = false;
        for (int i = 0; i < readIdleUs.length; i++) {
            long t = 0;
            long u = 0;
            boolean good = true;
            for (int s = 0; s < idleTimeFiles[i].length && good; s++) {
                long tv = readLong(idleTimeFiles[i][s]);
                long uv = readLong(idleUsageFiles[i][s]);
                if (tv < 0 || uv < 0) {
                    good = false; // 核心離線時檔案會消失
                } else {
                    t += tv;
                    u += uv;
                }
            }
            readIdleUs[i] = t;
            readEntries[i] = u;
            readOk[i] = good;
            any |= good;
        }
        return any;
    }

    /** 讀只含一個非負整數的小檔案；失敗回傳 -1。 */
    private long readLong(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            int n = in.read(buf);
            long v = 0;
            int digits = 0;
            for (int i = 0; i < n; i++) {
                byte c = buf[i];
                if (c < '0' || c > '9') break;
                v = v * 10 + (c - '0');
                digits++;
            }
            return digits > 0 ? v : -1;
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }
}
