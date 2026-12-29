package com.mattpocock.avd.tvreceiver;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkInfo;
import android.net.TrafficStats;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 電視記憶體監控（OpenSpec tv-memory-monitor），在 {@link ReceiverService} 的程序內執行，不新增服務或程序。
 *
 * 一條低優先權執行緒「avd-mem」每 5 秒（串流中 10 秒、螢幕關閉或螢幕保護 30 秒）讀 /proc/meminfo，
 * 依遲滯規則分級、寫入每分鐘一筆的環狀紀錄，並更新右上角浮窗（只顯示顏色）。
 *
 * 前幾名（dumpsys）只在有人要看時查（tv-memory-overlay-dot D2）：
 * 等待畫面可見時（{@link #setPanelListener}，tv-memory-panel）每次取樣後把明細推給畫面，綠色時也查；
 * 收到 AVDMEM01 且狀態黃／紅時查一次並等結果。浮窗不觸發查詢。不另開計時器，查詢在一次性執行緒 avd-mem-top。
 *
 * 浮窗的網路速度（tv-overlay-net-speed D2）、日期與時間（tv-overlay-date、tv-overlay-clock D2）
 * 也在同一條 avd-mem 執行緒每 1 秒取樣、連線名稱（tv-overlay-net-name D1）每 5 秒查一次，
 * 只在浮窗已顯示、螢幕亮著、不在螢幕保護程式時進行（串流中照常）。
 *
 * 紅燈連續 30 秒且螢幕亮著、沒有串流時自動清理背景 App（tv-auto-clean）：判斷在每次取樣，
 * 清理在一次性執行緒 avd-mem-clean（{@link AutoCleaner}），兩輪至少間隔 120 秒。
 * 總開關以 adb 廣播 {@link #ACTION_AUTO_CLEAN} 切換（只接受有 DUMP 權限的發送者）。
 */
final class MemMonitor {

    private static final String TAG = ReceiverService.TAG;

    private static final String PERMISSION_DUMP = "android.permission.DUMP";

    /** adb：am broadcast -a com.mattpocock.avd.tvreceiver.AUTO_CLEAN --ez enabled false（tv-auto-clean D5）。 */
    static final String ACTION_AUTO_CLEAN = "com.mattpocock.avd.tvreceiver.AUTO_CLEAN";
    private static final String CLEAN_PREFS = "auto_clean";
    private static final String KEY_CLEAN_ENABLED = "auto_clean_enabled";
    private static final String KEY_PROTECTED_EXTRA = "protected_extra";

    /** 等待畫面記憶體區塊的一份資料（不可變，tv-memory-panel D2）。 */
    static final class Panel {
        static final int TOP_PENDING = 0;
        static final int TOP_OK = 1;
        static final int TOP_UNAVAILABLE = 2;

        final int availMb;
        final int totalMb;
        final int swapUsedMb;
        final int swapTotalMb;
        final int level;
        /** 前幾名的顯示名稱（已截斷）與 MB；topState 不是 TOP_OK 時為空陣列。 */
        final String[] topLabels;
        final int[] topMb;
        final int topState;
        /** 這次取樣的時間（System.currentTimeMillis）。 */
        final long sampledAtMs;
        /** 「上次自動清理：HH:mm 殺 N 個，+XXM」；還沒清理過為空字串（tv-auto-clean D4）。 */
        final String cleanLine;

        Panel(int availMb, int totalMb, int swapUsedMb, int swapTotalMb, int level, String[] topLabels, int[] topMb,
              int topState, long sampledAtMs, String cleanLine) {
            this.availMb = availMb;
            this.totalMb = totalMb;
            this.swapUsedMb = swapUsedMb;
            this.swapTotalMb = swapTotalMb;
            this.level = level;
            this.topLabels = topLabels;
            this.topMb = topMb;
            this.topState = topState;
            this.sampledAtMs = sampledAtMs;
            this.cleanLine = cleanLine;
        }
    }

    /** 在主執行緒收到記憶體明細。 */
    interface PanelListener {
        void onMemPanel(Panel panel);
    }

    /** 前幾名的一次結果（不可變）。 */
    private static final class Top {
        final String[] names;
        /** 等待畫面用的名稱（tv-memory-panel）。 */
        final String[] panelLabels;
        final int[] mb;
        final long atMs;
        /** "meminfo" 或 "oom"。 */
        final String source;

        Top(String[] names, String[] panelLabels, int[] mb, long atMs, String source) {
            this.names = names;
            this.panelLabels = panelLabels;
            this.mb = mb;
            this.atMs = atMs;
            this.source = source;
        }
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ActivityManager am;
    private final ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
    private final byte[] buf = new byte[4096];
    private final long[] kb = new long[4];
    private final MemLogic.LevelTracker tracker = new MemLogic.LevelTracker();
    private final MemHistory history = new MemHistory(MemLogic.HISTORY_CAPACITY);
    /** 只在主執行緒使用。 */
    private final MemOverlay overlay;

    private HandlerThread thread;
    private volatile Handler handler;
    private BroadcastReceiver screenReceiver;
    private BroadcastReceiver cleanReceiver;
    private volatile boolean running;
    private volatile boolean screenOff;
    private volatile boolean dreaming;

    /** 是否在螢幕保護中（自動更新據此決定能否跳出安裝畫面，OpenSpec app-auto-update D4）。 */
    boolean isDreaming() {
        return dreaming;
    }

    // ---- 以下只在監控執行緒使用 ----
    private RandomAccessFile meminfo;
    private int lastLoggedLevel = -1;
    private long overlayRetryAt;
    private int shownLevel = -2;
    private long lastShiftMs;

    // ---- 網路速度（只在監控執行緒使用；tv-overlay-net-speed D2）----
    private static final int NET_UNKNOWN = -1;
    private static final int NET_NONE = 0;
    private static final int NET_TRAFFIC_STATS = 1;
    private static final int NET_PROC = 2;
    private final NetSpeed netSpeed = new NetSpeed();
    private final long[] netBytes = new long[2];
    /** /proc/net/dev 備援才配置與開檔。 */
    private byte[] netBuf;
    private RandomAccessFile netDev;
    private boolean netActive;
    private int netMode = NET_UNKNOWN;
    private String shownDown;
    private String shownUp;
    private String shownClock;
    private String shownName;
    // ---- 連線名稱（只在監控執行緒使用；tv-overlay-net-name D1）----
    /** 每幾次網路取樣（1 秒）查一次連線名稱。 */
    private static final int NAME_POLL_TICKS = 5;
    private int nameCountdown;
    /** 目前的連線名稱；讀不到為空字串（不顯示）。 */
    private String netName = "";
    /** Wi-Fi 訊號強度（dBm）；不是 Wi-Fi 或讀不到為 NetSpeed.RSSI_NONE（tv-overlay-wifi-rssi D1）。 */
    private int netRssi = NetSpeed.RSSI_NONE;
    private int shownRssi = NetSpeed.RSSI_NONE;
    /** 上次 log 時是否顯示；只在顯示 ↔ 不顯示切換時記 log。 */
    private boolean rssiLoggedVisible;
    private boolean rssiLogged;
    // ---- CPU 使用率（只在監控執行緒使用；tv-overlay-cpu D2）----
    private final CpuSampler cpuSampler;
    /** 整機 CPU 使用率 0～100；讀不到為 CpuUsage.NONE（不顯示）。 */
    private int netCpu = CpuUsage.NONE;
    private int shownCpu = CpuUsage.NONE;

    /** 某個網路以 dumpsys wifi 查到的 SSID（不可變；ssid 可能為 null 表示查不到）。tv-overlay-wifi-ssid D2。 */
    private static final class SsidCache {
        final String key;
        final String ssid;

        SsidCache(String key, String ssid) {
            this.key = key;
            this.ssid = ssid;
        }
    }

    /** avd-mem-ssid 寫入、監控執行緒讀取與清除。 */
    private volatile SsidCache ssidCache;
    private final AtomicBoolean ssidRunning = new AtomicBoolean();
    private static final String PERMISSION_FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION";
    private static final String PERMISSION_COARSE_LOCATION = "android.permission.ACCESS_COARSE_LOCATION";
    private final Runnable netTick = this::netTick;

    /** 主執行緒寫入。 */
    private volatile boolean overlayAttached;

    // ---- 最新取樣（監控執行緒寫入、交握執行緒讀取，以 this 同步）----
    private int availMb = -1;
    private int totalMb = -1;
    private int swapTotalMb;
    private int swapUsedMb;
    private int level = -1;
    private boolean lowMemory;
    private int thresholdMb = -1;
    private long pollMs = MemLogic.POLL_NORMAL_MS;

    // ---- 前幾名（一次性執行緒 avd-mem-top，同時只有一個）----
    private final AtomicBoolean topRunning = new AtomicBoolean();
    /** 查詢結束時 notifyAll，叫醒等結果的 AVDMEM01 交握執行緒。 */
    private final Object topDone = new Object();
    /** 監控執行緒與交握執行緒都會讀寫；同時開始由 topRunning 的 CAS 把關。 */
    private volatile long lastTopStartMs = -MemLogic.TOP_MIN_INTERVAL_MS;
    private volatile Top top;
    private volatile long topRetryAtMs;
    private volatile String topStatus = "notRun";
    private boolean topFailureLogged;
    /** meminfo 服務找不到（SELinux）後改用 dumpsys activity oom；只在 avd-mem-top 使用。 */
    private boolean meminfoServiceMissing;
    /** 套件名 → App 名稱（查不到為空字串）；只在 avd-mem-top 使用（topRunning 保證一次一個）。 */
    private final HashMap<String, String> labels = new HashMap<>();
    /** 程序名稱 → 套件名；只在 avd-mem-top 使用。 */
    private final HashMap<String, String> processPackages = new HashMap<>();
    /** 這次查詢實際呼叫 getApplicationLabel（載入該 App 資源表）的次數；只在 avd-mem-top 使用。 */
    private int labelLoads;
    /** 等待畫面可見時才有值（主執行緒設定）。 */
    private volatile PanelListener panelListener;
    private volatile long sampledAtMs;

    // ---- 自動清理（tv-auto-clean）----
    /** 紅燈開始的時間（elapsedRealtime）；不是紅燈為 -1。只在監控執行緒使用。 */
    private long redSinceMs = -1;
    /** 上次的判斷結果，略過原因只在改變時記 log。只在監控執行緒使用。 */
    private int lastCleanDecision = CleanLogic.NOT_RED;
    private final AtomicBoolean cleanRunning = new AtomicBoolean();
    /** 上一輪開始的時間（elapsedRealtime）；從未執行為 -1。 */
    private volatile long lastCleanStartMs = -1;
    private volatile CleanLogic.Outcome lastClean;

    /** 在主執行緒建立（浮窗的 View 在這裡建立）。 */
    MemMonitor(Context context) {
        this.context = context;
        am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        overlay = new MemOverlay(context);
        cpuSampler = new CpuSampler(context, new CpuSampler.Host() {
            @Override
            public Handler handler() {
                return handler;
            }

            @Override
            public void cpuResultReady() {
                Handler h = handler;
                if (h != null) h.post(() -> nameCountdown = 0); // 下一次網路取樣立刻更新
            }
        });
    }

    void start() {
        if (running) return;
        running = true;
        thread = new HandlerThread("avd-mem", Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        Handler h = new Handler(thread.getLooper());
        handler = h;
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            screenOff = pm != null && !pm.isInteractive();
        } catch (Exception ignored) {
        }
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                onScreenEvent(intent.getAction());
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_DREAMING_STARTED);
        filter.addAction(Intent.ACTION_DREAMING_STOPPED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(screenReceiver, filter, null, h, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(screenReceiver, filter, null, h);
            }
        } catch (Exception e) {
            screenReceiver = null;
            Log.w(TAG, "無法監聽螢幕狀態，固定以一般間隔取樣：" + e);
        }
        registerCleanReceiver(h);
        lastShiftMs = SystemClock.elapsedRealtime();
        h.post(tick);
        Log.i(TAG, "記憶體監控啟動（綠 ≥ " + MemLogic.YELLOW_BELOW_MB + "M、紅 < " + MemLogic.RED_BELOW_MB + "M）");
        h.post(() -> Log.i(TAG, "自動清理：總開關" + (autoCleanEnabled() ? "開" : "關") + "（紅燈 ≥ "
                + CleanLogic.RED_HOLD_MS / 1000 + " 秒、冷卻 " + CleanLogic.CLEAN_COOLDOWN_MS / 1000 + " 秒、每輪最多 "
                + CleanLogic.MAX_KILL_PER_RUN + " 個，額外保護 " + protectedExtras().size() + " 個）"));
    }

    /** 在主執行緒呼叫（Service.onDestroy）。 */
    void stop() {
        if (!running) return;
        running = false;
        if (screenReceiver != null) {
            try {
                context.unregisterReceiver(screenReceiver);
            } catch (Exception ignored) {
            }
            screenReceiver = null;
        }
        if (cleanReceiver != null) {
            try {
                context.unregisterReceiver(cleanReceiver);
            } catch (Exception ignored) {
            }
            cleanReceiver = null;
        }
        Handler h = handler;
        if (h != null) {
            h.removeCallbacksAndMessages(null);
            h.post(this::closeMeminfo);
            h.post(this::closeNetDev);
        }
        if (thread != null) thread.quitSafely();
        overlay.detach();
        overlayAttached = false;
    }

    // ---- 等待畫面的記憶體區塊（tv-memory-panel）----

    /**
     * 等待畫面可見時設定、不可見時傳 null（主執行緒）。設定後立刻取樣一次，前幾名若已超過 30 秒也立刻查。
     * 不另開計時器：沿用監控執行緒原本 5 秒一次的取樣。
     */
    void setPanelListener(PanelListener l) {
        panelListener = l;
        Handler h = handler;
        if (l != null && h != null && running) h.post(this::onPanelShown);
    }

    private void onPanelShown() {
        Top t = top;
        long now = SystemClock.elapsedRealtime();
        if (t == null || now - t.atMs >= MemLogic.TOP_MIN_INTERVAL_MS) lastTopStartMs = -MemLogic.TOP_MIN_INTERVAL_MS;
        pollNow();
    }

    /** 把目前的明細推給畫面（任何執行緒都可呼叫）。 */
    private void pushPanel() {
        final PanelListener l = panelListener;
        if (l == null) return;
        int avail, total, swapUsed, swapTotal, lvl;
        synchronized (this) {
            avail = availMb;
            total = totalMb;
            swapUsed = swapUsedMb;
            swapTotal = swapTotalMb;
            lvl = level;
        }
        Top t = top;
        int state;
        String[] names = new String[0];
        int[] mb = new int[0];
        if (t != null) {
            state = Panel.TOP_OK;
            int n = Math.min(MemLogic.TOP_COUNT, Math.min(t.panelLabels.length, t.mb.length));
            names = java.util.Arrays.copyOf(t.panelLabels, n);
            mb = java.util.Arrays.copyOf(t.mb, n);
        } else if (!hasDumpPermission() || !"notRun".equals(topStatus) && !topRunning.get()) {
            state = Panel.TOP_UNAVAILABLE; // 沒有 DUMP 權限，或查過但失敗
        } else {
            state = Panel.TOP_PENDING;
        }
        CleanLogic.Outcome c = lastClean;
        String cleanLine = "";
        if (c != null) {
            cleanLine = CleanLogic.panelLine(c.wallMs, TimeZone.getDefault().getOffset(c.wallMs), c.killed.length,
                    c.gainMb);
        }
        final Panel p = new Panel(avail, total, swapUsed, swapTotal, lvl, names, mb, state, sampledAtMs, cleanLine);
        main.post(() -> {
            if (panelListener == l) l.onMemPanel(p);
        });
    }

    // ---- 螢幕狀態（監控執行緒）----

    private void onScreenEvent(String action) {
        if (Intent.ACTION_SCREEN_OFF.equals(action)) {
            screenOff = true;
        } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
            screenOff = false;
            pollNow();
        } else if (Intent.ACTION_DREAMING_STARTED.equals(action)) {
            dreaming = true;
        } else if (Intent.ACTION_DREAMING_STOPPED.equals(action)) {
            dreaming = false;
            pollNow();
        }
        updateNetSampling();
    }

    private void pollNow() {
        Handler h = handler;
        if (h == null || !running) return;
        h.removeCallbacks(tick);
        h.post(tick);
    }

    // ---- 取樣（監控執行緒）----

    private final Runnable tick = this::tick;

    private void tick() {
        if (!running) return;
        long now = SystemClock.elapsedRealtime();
        boolean streaming = ReceiverService.current() != null;
        boolean off = screenOff || dreaming;
        try {
            sample(now, streaming, off);
        } catch (Exception e) {
            Log.w(TAG, "記憶體取樣失敗：" + e);
        }
        long interval = MemLogic.pollInterval(off, streaming);
        synchronized (this) {
            pollMs = interval;
        }
        updateNetSampling();
        Handler h = handler;
        if (h != null && running) h.postDelayed(tick, interval);
    }

    private void sample(long now, boolean streaming, boolean off) {
        int n = readMeminfo();
        long totalKb = -1, availKb = -1, swapTotalKb = 0, swapFreeKb = 0;
        if (n > 0) {
            MemLogic.parseMeminfo(buf, n, kb);
            totalKb = kb[MemLogic.MEM_TOTAL];
            availKb = kb[MemLogic.MEM_AVAILABLE];
            swapTotalKb = Math.max(0, kb[MemLogic.SWAP_TOTAL]);
            swapFreeKb = Math.max(0, kb[MemLogic.SWAP_FREE]);
        }
        boolean gotInfo = false;
        try {
            am.getMemoryInfo(memoryInfo);
            gotInfo = true;
        } catch (Exception e) {
            Log.w(TAG, "getMemoryInfo 失敗：" + e);
        }
        if (availKb < 0 && gotInfo) availKb = memoryInfo.availMem / 1024; // 舊核心沒有 MemAvailable
        if (totalKb < 0 && gotInfo) totalKb = memoryInfo.totalMem / 1024;
        if (availKb < 0) return;

        int avail = (int) (availKb / 1024);
        int lvl = tracker.update(avail, now);
        synchronized (this) {
            availMb = avail;
            totalMb = (int) (totalKb / 1024);
            swapTotalMb = (int) (swapTotalKb / 1024);
            swapUsedMb = (int) (Math.max(0, swapTotalKb - swapFreeKb) / 1024);
            level = lvl;
            if (gotInfo) {
                lowMemory = memoryInfo.lowMemory;
                thresholdMb = (int) (memoryInfo.threshold / (1024 * 1024));
            }
        }
        sampledAtMs = System.currentTimeMillis();
        history.record(sampledAtMs, avail, lvl);
        if (lvl != lastLoggedLevel) {
            Log.i(TAG, "記憶體狀態 " + MemLogic.levelName(lvl) + "：可用 " + avail + "M"
                    + (gotInfo ? "，lowMemory=" + memoryInfo.lowMemory : ""));
            lastLoggedLevel = lvl;
        }
        maybeQueryTop(now, streaming, off);
        updateOverlay(now, lvl, off);
        pushPanel();
        if (lvl == MemLogic.RED) {
            if (redSinceMs < 0) redSinceMs = now;
        } else {
            redSinceMs = -1;
        }
        maybeAutoClean(now, streaming);
    }

    /** 常駐開著 /proc/meminfo，每次 seek(0) 讀進固定緩衝區；失敗才關檔重開。回傳讀到的位元組數。 */
    private int readMeminfo() {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (meminfo == null) meminfo = new RandomAccessFile("/proc/meminfo", "r");
                meminfo.seek(0);
                int n = 0;
                while (n < buf.length) {
                    int r = meminfo.read(buf, n, buf.length - n);
                    if (r <= 0) break;
                    n += r;
                }
                return n;
            } catch (IOException e) {
                closeMeminfo();
                if (attempt == 1) Log.w(TAG, "讀取 /proc/meminfo 失敗：" + e);
            }
        }
        return 0;
    }

    private void closeMeminfo() {
        RandomAccessFile f = meminfo;
        meminfo = null;
        if (f == null) return;
        try {
            f.close();
        } catch (IOException ignored) {
        }
    }

    // ---- 浮窗（監控執行緒決定，主執行緒執行）----

    private boolean canDrawOverlays() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return Settings.canDrawOverlays(context);
        } catch (Exception e) {
            return false;
        }
    }

    private final Runnable attachOverlay = this::attachOverlayOnMain;

    private void attachOverlayOnMain() {
        if (!running) return;
        overlayAttached = overlay.attach();
        Handler h = handler;
        if (overlayAttached && h != null) h.post(this::updateNetSampling); // 掛上後就開始網路速度取樣
    }

    /** 浮窗只顯示顏色（tv-memory-overlay-dot D1）：只有狀態改變才通知主執行緒，可用量與前幾名都不影響浮窗。 */
    private void updateOverlay(long now, int lvl, boolean off) {
        if (!overlayAttached) {
            // 沒有權限時不顯示、不閃退；授權後下一次取樣就掛上，不必重開 App（design.md D6）
            if (now < overlayRetryAt || !canDrawOverlays()) return;
            overlayRetryAt = now + MemLogic.OVERLAY_RETRY_MS;
            main.post(attachOverlay);
            shownLevel = -2; // 掛上後重新送一次內容
        }
        if (lvl != shownLevel) {
            shownLevel = lvl;
            main.post(() -> overlay.show(lvl));
        }
        if (!off && now - lastShiftMs >= MemLogic.SHIFT_INTERVAL_MS) {
            lastShiftMs = now;
            main.post(overlay::shift);
        }
    }

    // ---- 網路速度（監控執行緒；tv-overlay-net-speed D2）----

    /** 浮窗已顯示、螢幕亮著、不在螢幕保護程式（它蓋在浮窗上）時每 1 秒取樣；串流中照常。 */
    private void updateNetSampling() {
        boolean want = running && overlayAttached && !screenOff && !dreaming;
        if (want == netActive) return;
        netActive = want;
        Handler h = handler;
        if (want) {
            netSpeed.reset();
            shownDown = null; // 重新開始時一定送一次（先顯示 0.0）
            shownUp = null;
            shownClock = null;
            shownName = null;
            shownRssi = NetSpeed.RSSI_NONE;
            shownCpu = CpuUsage.NONE;
            netCpu = CpuUsage.NONE;
            cpuSampler.reset(); // 不把停止取樣的期間算進去（tv-overlay-cpu D2）
            nameCountdown = 0; // 開始時立即查連線名稱、訊號強度與 CPU
            Log.i(TAG, "網路速度取樣開始（每 " + NetSpeed.POLL_MS / 1000 + " 秒）");
            if (h != null) h.post(netTick);
        } else {
            if (h != null) h.removeCallbacks(netTick);
            closeNetDev();
            netSpeed.reset();
            Log.i(TAG, "網路速度取樣停止（" + (!running ? "監控結束" : !overlayAttached ? "浮窗未顯示"
                    : screenOff ? "螢幕關閉" : "螢幕保護程式") + "）");
        }
    }

    private void netTick() {
        if (!netActive) return;
        int mode = readNetBytes(netBytes);
        long now = SystemClock.elapsedRealtime();
        if (mode != netMode) {
            logNetMode(netMode, mode);
            netMode = mode;
            netSpeed.reset(); // 換來源時重設基準，兩種計數的差值不會變成暴衝
        }
        String d;
        String u;
        if (mode == NET_NONE) {
            d = NetSpeed.UNAVAILABLE;
            u = NetSpeed.UNAVAILABLE;
        } else {
            netSpeed.update(netBytes[0], netBytes[1], now);
            d = NetSpeed.format(netSpeed.downMbps());
            u = NetSpeed.format(netSpeed.upMbps());
        }
        // 日期、星期與時間（tv-overlay-date、tv-overlay-weekday、tv-overlay-clock）：沿用這個 1 秒取樣；
        // 每次讀預設時區，系統改時區後也正確，過午夜時日期與星期一起更新
        long wall = System.currentTimeMillis();
        long offset = TimeZone.getDefault().getOffset(wall);
        String c = MemLogic.overlayDateTime(wall, offset);
        if (--nameCountdown < 0) {
            nameCountdown = NAME_POLL_TICKS - 1;
            updateRssi(); // 先讀：名稱的 dumpsys 查詢可能提早 return（tv-overlay-wifi-rssi D1）
            netCpu = cpuSampler.poll(); // 與網路種類無關，有線網路也顯示（tv-overlay-cpu）
            updateConnectionName();
        }
        String n = netName;
        int r = netRssi;
        int cpu = netCpu;
        if (!d.equals(shownDown) || !u.equals(shownUp) || !c.equals(shownClock) || !n.equals(shownName)
                || r != shownRssi || cpu != shownCpu) {
            shownDown = d;
            shownUp = u;
            shownClock = c;
            shownName = n;
            shownRssi = r;
            shownCpu = cpu;
            main.post(() -> overlay.showStatus(c, n, r, cpu, d, u));
        }
        Handler h = handler;
        if (h != null && netActive) h.postDelayed(netTick, NetSpeed.POLL_MS);
    }

    /**
     * 目前預設網路的名稱（tv-overlay-net-name D1、tv-overlay-wifi-ssid D1）。Wi-Fi 名稱依序取：
     * NetworkInfo.getExtraInfo()、WifiManager（有定位權限時）、dumpsys wifi（有 DUMP 時，每個網路查一次）；
     * 都取不到顯示「Wi-Fi」。只在名稱改變時記 log，含來源或取不到的原因。
     */
    @SuppressWarnings("deprecation")
    private void updateConnectionName() {
        String name;
        String type = "";
        String error = null;
        String source = null;
        String missing = null;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni == null || !ni.isConnected()) {
                ssidCache = null;
                name = NetSpeed.connectionName(false, -1, null, null);
            } else {
                type = ni.getTypeName();
                String extra = ni.getExtraInfo();
                String ssid = null;
                if (ni.getType() != ConnectivityManager.TYPE_WIFI) {
                    ssidCache = null;
                } else if (NetSpeed.cleanSsid(extra) != null) {
                    source = "extraInfo";
                } else {
                    boolean location = hasPermission(PERMISSION_FINE_LOCATION) || hasPermission(PERMISSION_COARSE_LOCATION);
                    if (location) {
                        ssid = NetSpeed.cleanSsid(wifiSsid());
                        if (ssid != null) source = "WifiManager";
                    }
                    boolean dump = hasDumpPermission();
                    if (ssid == null && dump) {
                        String key = networkKey(cm);
                        SsidCache c = ssidCache;
                        if (c == null || !c.key.equals(key)) {
                            startSsidQuery(key); // 查完立刻再更新；在那之前名稱維持原狀，不先閃「Wi-Fi」
                            return;
                        }
                        ssid = c.ssid;
                        if (ssid != null) source = "dumpsys wifi";
                    }
                    if (ssid == null) {
                        missing = (location ? "WifiManager 為 <unknown ssid>（定位是否開啟？）" : "沒有定位權限") + "、"
                                + (dump ? "dumpsys wifi 沒有 SSID" : "沒有 DUMP 權限");
                    }
                }
                name = NetSpeed.connectionName(true, ni.getType(), extra, ssid);
            }
        } catch (RuntimeException e) {
            name = "";
            error = e.toString();
        }
        if (name.equals(netName)) return;
        netName = name;
        if (error != null) {
            Log.w(TAG, "浮窗連線名稱讀不到，不顯示：" + error);
            return;
        }
        StringBuilder log = new StringBuilder("浮窗連線名稱：").append(name);
        if (type != null && !type.isEmpty()) {
            log.append('（').append(type).append(source != null ? "，" + source : "").append('）');
        }
        if (missing != null) log.append("，取不到 Wi-Fi 名稱（").append(missing).append('）');
        Log.i(TAG, log.toString());
    }

    /** 目前預設網路的識別（netId）；換網路（含切換 SSID）一定會變。API &lt; 23 以固定鍵代替，靠斷線清快取。 */
    private static String networkKey(ConnectivityManager cm) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return "legacy";
        Network n = cm.getActiveNetwork();
        return n == null ? "none" : n.toString();
    }

    private boolean hasPermission(String permission) {
        try {
            return context.checkPermission(permission, Process.myPid(), Process.myUid())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Wi-Fi 訊號強度（tv-overlay-wifi-rssi D1）：已連線且為 Wi-Fi 時讀 WifiManager 的 RSSI，
     * 只需 ACCESS_WIFI_STATE（不受定位權限限制）；有線、未連線或失敗記為不顯示。
     */
    @SuppressWarnings("deprecation")
    private void updateRssi() {
        int rssi = NetSpeed.RSSI_NONE;
        String why;
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni == null || !ni.isConnected()) {
                why = "未連線";
            } else if (ni.getType() != ConnectivityManager.TYPE_WIFI) {
                why = ni.getType() == ConnectivityManager.TYPE_ETHERNET ? "有線網路" : "不是 Wi-Fi";
            } else {
                WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
                if (info != null) rssi = info.getRssi();
                why = "讀不到（" + (info == null ? "沒有連線資訊" : rssi) + "）";
            }
        } catch (RuntimeException e) {
            why = "讀取失敗：" + e;
        }
        netRssi = rssi;
        boolean visible = NetSpeed.rssiValid(rssi);
        if (rssiLogged && visible == rssiLoggedVisible) return;
        rssiLogged = true;
        rssiLoggedVisible = visible;
        Log.i(TAG, visible ? "浮窗訊號強度：" + rssi + " dBm" : "浮窗訊號強度：不顯示（" + why + "）");
    }

    /** WifiInfo 的 SSID（沒有定位權限或定位關閉時為 &lt;unknown ssid&gt;）；失敗回傳 null。 */
    @SuppressWarnings("deprecation")
    private String wifiSsid() {
        try {
            WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
            return info == null ? null : info.getSSID();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 監控執行緒：同時只有一個查詢；查完（不論成敗）存入快取，並讓下一次網路取樣立刻更新名稱。 */
    private void startSsidQuery(String key) {
        if (!ssidRunning.compareAndSet(false, true)) return;
        try {
            new Thread(() -> querySsid(key), "avd-mem-ssid").start();
        } catch (Throwable t) {
            ssidRunning.set(false);
            ssidCache = new SsidCache(key, null); // 同一個網路不再重試
            Log.w(TAG, "無法啟動 dumpsys wifi 執行緒：" + t);
        }
    }

    private void querySsid(String key) {
        String ssid = null;
        long t0 = SystemClock.elapsedRealtime();
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            ssid = runDumpsysWifi();
        } catch (Exception e) {
            Log.w(TAG, "dumpsys wifi 失敗：" + e);
        } finally {
            ssidCache = new SsidCache(key, ssid);
            ssidRunning.set(false);
            Log.i(TAG, "dumpsys wifi 查 Wi-Fi 名稱：" + (ssid != null ? ssid : "沒有 SSID") + "（"
                    + (SystemClock.elapsedRealtime() - t0) + " ms）");
            Handler h = handler;
            if (h != null) h.post(() -> nameCountdown = 0);
        }
    }

    /** 執行 dumpsys wifi，讀到 mWifiInfo 那行就結束程序；超過 TOP_TIMEOUT_MS 強制結束。只在 avd-mem-ssid 呼叫。 */
    private String runDumpsysWifi() throws IOException {
        java.lang.Process p = new ProcessBuilder("/system/bin/dumpsys", "wifi").redirectErrorStream(true).start();
        Runnable killer = p::destroy;
        Handler h = handler;
        if (h != null) h.postDelayed(killer, MemLogic.TOP_TIMEOUT_MS);
        try {
            p.getOutputStream().close();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                return NetSpeed.parseDumpsysWifiSsid(r);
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

    /** 先用 TrafficStats；回傳 UNSUPPORTED（-1）或失敗時改讀 /proc/net/dev（排除 lo）。回傳來源。 */
    private int readNetBytes(long[] out) {
        long rx = TrafficStats.UNSUPPORTED;
        long tx = TrafficStats.UNSUPPORTED;
        try {
            rx = TrafficStats.getTotalRxBytes();
            tx = TrafficStats.getTotalTxBytes();
        } catch (RuntimeException ignored) {
        }
        if (rx >= 0 && tx >= 0) {
            out[0] = rx;
            out[1] = tx;
            if (netDev != null) closeNetDev(); // 改回 TrafficStats 後不再開著檔案
            return NET_TRAFFIC_STATS;
        }
        return readProcNetDev(out) ? NET_PROC : NET_NONE;
    }

    private boolean readProcNetDev(long[] out) {
        if (netBuf == null) netBuf = new byte[8192];
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (netDev == null) netDev = new RandomAccessFile("/proc/net/dev", "r");
                netDev.seek(0);
                int n = 0;
                while (n < netBuf.length) {
                    int r = netDev.read(netBuf, n, netBuf.length - n);
                    if (r <= 0) break;
                    n += r;
                }
                return NetSpeed.parseNetDev(netBuf, n, out);
            } catch (IOException e) {
                closeNetDev();
            }
        }
        return false;
    }

    private void closeNetDev() {
        RandomAccessFile f = netDev;
        netDev = null;
        if (f == null) return;
        try {
            f.close();
        } catch (IOException ignored) {
        }
    }

    private static void logNetMode(int from, int to) {
        if (to == NET_TRAFFIC_STATS) {
            Log.i(TAG, from == NET_UNKNOWN ? "網路速度以 TrafficStats 取樣" : "網路速度改回 TrafficStats 取樣");
        } else if (to == NET_PROC) {
            Log.i(TAG, "網路速度改讀 /proc/net/dev（TrafficStats 不支援，排除 lo）");
        } else {
            Log.w(TAG, "網路速度讀不到（TrafficStats 不支援、/proc/net/dev 也讀不到），顯示 --");
        }
    }

    // ---- 前幾名（design.md D7；只在有人要看時查，tv-memory-overlay-dot D2）----

    private boolean hasDumpPermission() {
        try {
            return context.checkPermission(PERMISSION_DUMP, Process.myPid(), Process.myUid())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /** 取樣時（監控執行緒）：只在等待畫面可見時查。浮窗只顯示顏色，不再因黃／紅而查。 */
    private void maybeQueryTop(long now, boolean streaming, boolean off) {
        if (panelListener == null) return;
        startTopQuery(now, streaming, off, "等待畫面");
    }

    /**
     * 開始一次查詢（任何執行緒）：串流中（影像解碼優先）、螢幕關閉、30 秒內查過、失敗後 10 分鐘內、
     * 未授權 DUMP、已有查詢在進行時不執行。回傳是否開始。
     */
    private boolean startTopQuery(long now, boolean streaming, boolean off, String trigger) {
        if (!running || streaming || off) return false;
        if (now - lastTopStartMs < MemLogic.TOP_MIN_INTERVAL_MS || now < topRetryAtMs) return false;
        if (!hasDumpPermission()) return false;
        if (!topRunning.compareAndSet(false, true)) return false;
        lastTopStartMs = now;
        try {
            new Thread(() -> queryTop(trigger), "avd-mem-top").start();
            return true;
        } catch (Throwable t) {
            finishTop();
            Log.w(TAG, "無法啟動 dumpsys 執行緒：" + t);
            return false;
        }
    }

    private void finishTop() {
        topRunning.set(false);
        synchronized (topDone) {
            topDone.notifyAll();
        }
    }

    /**
     * AVDMEM01（交握執行緒，每個連線各一條）：狀態黃／紅時查一次（條件同 {@link #startTopQuery}）；
     * 有查詢在進行時最多等 TOP_JSON_WAIT_MS，讓這次回應帶新結果，逾時就回快取。綠燈不因 AVDMEM01 而查。
     */
    private void refreshTopForJson() {
        int lvl;
        synchronized (this) {
            lvl = level;
        }
        if (lvl == MemLogic.YELLOW || lvl == MemLogic.RED) {
            startTopQuery(SystemClock.elapsedRealtime(), ReceiverService.current() != null, screenOff || dreaming,
                    "AVDMEM01");
        }
        long deadline = SystemClock.elapsedRealtime() + MemLogic.TOP_JSON_WAIT_MS;
        synchronized (topDone) {
            long left;
            while (topRunning.get() && (left = deadline - SystemClock.elapsedRealtime()) > 0) {
                try {
                    topDone.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** 執行 dumpsys 並解析；超過 TOP_TIMEOUT_MS 強制結束。只在 avd-mem-top 呼叫。 */
    private MemLogic.TopResult runDumpsys(boolean oom) throws IOException {
        String[] cmd = oom ? new String[]{"/system/bin/dumpsys", "activity", "oom"}
                : new String[]{"/system/bin/dumpsys", "meminfo"};
        java.lang.Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        Runnable killer = p::destroy;
        Handler h = handler;
        if (h != null) h.postDelayed(killer, MemLogic.TOP_TIMEOUT_MS);
        try {
            p.getOutputStream().close();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                // 讀出所有使用者程序（合併同一個 App 之前不能先截前幾名）
                return oom ? MemLogic.parseTopOom(r, MemLogic.PARSE_MAX_PROCESSES)
                        : MemLogic.parseTopPss(r, MemLogic.PARSE_MAX_PROCESSES);
            }
        } finally {
            if (h != null) h.removeCallbacks(killer);
            p.destroy(); // 讀到段落結束就不再需要其餘輸出
            try {
                p.waitFor();
            } catch (InterruptedException ignored) {
            }
        }
    }

    /** trigger：「等待畫面」或「AVDMEM01」，記在 log 供實機對照。 */
    private void queryTop(String trigger) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            MemLogic.TopResult res = null;
            String source = null;
            if (!meminfoServiceMissing) {
                res = runDumpsys(false);
                source = "meminfo";
                if (res.serviceMissing) {
                    // 一般 App 多半找不到 meminfo 服務（SELinux）；之後直接用備援，不再嘗試
                    meminfoServiceMissing = true;
                    Log.i(TAG, "dumpsys meminfo 不能用（" + res.denialLine + "），改用 dumpsys activity oom 的 lastPss");
                }
            }
            if (res == null || (!res.denied && res.entries.isEmpty())) {
                res = runDumpsys(true);
                source = "oom";
            }
            if (res.denied || res.entries.isEmpty()) {
                // 沒有權限或看不懂：只顯示可用量，不顯示錯誤；10 分鐘後再試
                topRetryAtMs = SystemClock.elapsedRealtime() + MemLogic.TOP_RETRY_AFTER_FAILURE_MS;
                topStatus = res.denied ? "denied" : res.serviceMissing ? "serviceMissing" : "parseError";
                top = null;
                pushPanel();
                if (!topFailureLogged) {
                    topFailureLogged = true;
                    Log.w(TAG, "取不到記憶體前幾名（" + topStatus + "）"
                            + (res.denialLine != null ? "：" + res.denialLine : ""));
                }
                return;
            }
            // 同一個 App 的程序合併成一筆（tv-memory-panel-detail D2），只保留前 TOP_COUNT 筆
            java.util.List<MemLogic.TopEntry> merged =
                    MemLogic.mergeByPackage(res.entries, this::resolvePackage, MemLogic.TOP_COUNT);
            int n = merged.size();
            String[] names = new String[n];
            String[] panelLabels = new String[n];
            int[] mb = new int[n];
            StringBuilder log = new StringBuilder("記憶體前幾名（").append(source).append("，觸發：").append(trigger)
                    .append("，").append(res.entries.size()).append(" 個程序合併為 ").append(n).append(" 個 App）：");
            for (int i = 0; i < n; i++) {
                MemLogic.TopEntry e = merged.get(i);
                names[i] = e.name;
                mb[i] = e.mb;
                String pkg = e.name; // 合併後已是套件名
                panelLabels[i] = MemLogic.panelLabel(label(pkg), pkg);
                log.append(i > 0 ? "、" : "").append(e.name).append(' ').append(e.mb).append('M');
            }
            top = new Top(names, panelLabels, mb, SystemClock.elapsedRealtime(), source);
            topStatus = "ok";
            topFailureLogged = false;
            Log.i(TAG, log.toString());
            pushPanel();
            if (labelLoads > 0) releaseLabelResources(); // 結果已送出，再釋放查名稱時載入的資源表
        } catch (Exception e) {
            topRetryAtMs = SystemClock.elapsedRealtime() + MemLogic.TOP_RETRY_AFTER_FAILURE_MS;
            topStatus = "error";
            pushPanel();
            if (!topFailureLogged) {
                topFailureLogged = true;
                Log.w(TAG, "執行 dumpsys 失敗：" + e);
            }
        } finally {
            finishTop();
        }
    }

    /**
     * 程序名稱 → 所屬套件（tv-memory-panel-detail D2）：先取冒號前；不是已安裝的套件時去掉最後一段再試
     * （com.google.android.gms.persistent → com.google.android.gms），最多 4 次。都找不到用冒號前的名稱。結果快取。
     */
    private String resolvePackage(String processName) {
        String cached = processPackages.get(processName);
        if (cached != null) return cached;
        String base = MemLogic.packageOf(processName);
        String found = base;
        PackageManager pm = context.getPackageManager();
        String candidate = base;
        for (int i = 0; i < 4 && candidate != null; i++) {
            if (isInstalled(pm, candidate)) {
                found = candidate;
                break;
            }
            candidate = MemLogic.parentName(candidate);
        }
        if (processPackages.size() >= 128) processPackages.clear();
        processPackages.put(processName, found);
        return found;
    }

    private static boolean isInstalled(PackageManager pm, String pkg) {
        try {
            pm.getApplicationInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** App 名稱（PackageManager.getApplicationLabel；API 28 沒有套件可見性限制）；查不到為空字串。結果快取。 */
    private String label(String pkg) {
        String cached = labels.get(pkg);
        if (cached != null) return cached;
        String label = "";
        labelLoads++;
        try {
            PackageManager pm = context.getPackageManager();
            label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception ignored) {
        }
        if (labels.size() >= 64) labels.clear();
        labels.put(pkg, label);
        return label;
    }

    /**
     * 查 App 名稱會為該 App 建立 Resources：映射它的 APK、解析資源表（.apk mmap 與 Native Heap）。名稱已快取，
     * 這些 Resources 已無人引用，但前景時 ART 很少 GC，會一直留到離開畫面（v1.0.176 實測可見時 .apk mmap +8.5 MB）。
     * 有新載入時，在這條一次性背景執行緒做兩輪 GC 與 finalization：第一輪執行 AssetManager 的 finalize，
     * 第二輪讓不在 ResourcesManager LRU（最近 3 個）裡的 ApkAssets 解除映射（tv-memory-label-release D1）。
     * 只在 avd-mem-top 呼叫。runFinalization 在新版 JDK 標為將移除，但 Android 9（目標電視）仍正常運作。
     */
    @SuppressWarnings("removal")
    private void releaseLabelResources() {
        int n = labelLoads;
        labelLoads = 0;
        long t0 = SystemClock.elapsedRealtime();
        Runtime rt = Runtime.getRuntime();
        for (int i = 0; i < 2; i++) {
            rt.gc();
            System.runFinalization();
        }
        Log.i(TAG, "查 App 名稱載入 " + n + " 個資源表，已釋放（" + (SystemClock.elapsedRealtime() - t0) + " ms）");
    }

    // ---- 自動清理（tv-auto-clean）----

    /**
     * 每次取樣後（監控執行緒）：紅燈未滿 30 秒時不讀設定、不做事；滿 30 秒後依序檢查總開關、螢幕、串流、
     * 冷卻（CleanLogic.decide）。略過原因在同一段紅燈內只在改變時記一次。
     */
    private void maybeAutoClean(long now, boolean streaming) {
        final long redFor = redSinceMs < 0 ? -1 : now - redSinceMs;
        if (redFor < CleanLogic.RED_HOLD_MS) {
            lastCleanDecision = redFor < 0 ? CleanLogic.NOT_RED : CleanLogic.HOLDING;
            return;
        }
        long last = lastCleanStartMs;
        int d = CleanLogic.decide(redFor, autoCleanEnabled(), screenOff, dreaming, streaming,
                last < 0 ? Long.MAX_VALUE : now - last, cleanRunning.get());
        String skip = CleanLogic.skipText(d);
        if (skip != null && d != lastCleanDecision) Log.i(TAG, CleanLogic.prefix(redFor) + skip);
        lastCleanDecision = d;
        if (d != CleanLogic.RUN || !cleanRunning.compareAndSet(false, true)) return;
        lastCleanStartMs = now; // 冷卻從開始算；資訊取不到而沒有清理也算一輪，不連續重試
        final Set<String> extras = protectedExtras();
        try {
            new Thread(() -> runClean(redFor, extras), "avd-mem-clean").start();
        } catch (Throwable t) {
            cleanRunning.set(false);
            Log.w(TAG, "無法啟動自動清理執行緒：" + t);
        }
    }

    private final AutoCleaner.Host cleanHost = new AutoCleaner.Host() {
        @Override
        public String stopReason() {
            if (!running) return "監控結束";
            if (ReceiverService.current() != null) return "開始串流";
            if (screenOff) return "螢幕關閉";
            if (dreaming) return "螢幕保護程式啟動";
            if (!autoCleanEnabled()) return "總開關關閉";
            return null;
        }

        @Override
        public Handler handler() {
            return handler;
        }
    };

    /** 只在 avd-mem-clean 執行；結束後立即重新取樣，浮窗與等待畫面馬上反映。 */
    private void runClean(long redFor, Set<String> extras) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            CleanLogic.Outcome o = new AutoCleaner(context, am, cleanHost).run(redFor, extras);
            if (o != null) lastClean = o;
        } catch (Throwable t) {
            Log.w(TAG, CleanLogic.prefix(redFor) + "清理失敗：" + t);
        } finally {
            cleanRunning.set(false);
            pollNow();
        }
    }

    private SharedPreferences cleanPrefs() {
        return context.getSharedPreferences(CLEAN_PREFS, Context.MODE_PRIVATE);
    }

    /** 總開關（預設開）；讀不到設定時視為開。 */
    private boolean autoCleanEnabled() {
        try {
            return cleanPrefs().getBoolean(KEY_CLEAN_ENABLED, true);
        } catch (Exception e) {
            return true;
        }
    }

    /** 使用者以 adb 加的保護前綴（複製一份，清理執行緒使用時不受之後的修改影響）。 */
    private Set<String> protectedExtras() {
        try {
            Set<String> s = cleanPrefs().getStringSet(KEY_PROTECTED_EXTRA, null);
            return s == null ? Collections.emptySet() : new TreeSet<>(s);
        } catch (Exception e) {
            return Collections.emptySet();
        }
    }

    /**
     * 以程式註冊（Android 8 起 manifest 收不到這類隱式廣播），只接受持有 DUMP 權限的發送者：
     * adb shell 有、一般 App 沒有，其他 App 不能關掉自動清理或改保護清單。在監控執行緒收。
     */
    private void registerCleanReceiver(Handler h) {
        cleanReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                onCleanCommand(intent);
            }
        };
        IntentFilter filter = new IntentFilter(ACTION_AUTO_CLEAN);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(cleanReceiver, filter, PERMISSION_DUMP, h, Context.RECEIVER_EXPORTED);
            } else {
                context.registerReceiver(cleanReceiver, filter, PERMISSION_DUMP, h);
            }
        } catch (Exception e) {
            cleanReceiver = null;
            Log.w(TAG, "無法註冊自動清理開關：" + e);
        }
    }

    /**
     * --ez enabled true|false：總開關；--esa protected_extra a,b（或 --es protected_extra "a,b"）：取代額外保護清單，
     * 空字串清空。不帶參數只記目前狀態。
     */
    @SuppressWarnings("deprecation")
    private void onCleanCommand(Intent intent) {
        SharedPreferences prefs = cleanPrefs();
        boolean before = prefs.getBoolean(KEY_CLEAN_ENABLED, true);
        boolean after = before;
        SharedPreferences.Editor edit = prefs.edit();
        android.os.Bundle extras = intent.getExtras();
        Object en = extras == null ? null : extras.get("enabled");
        if (en instanceof Boolean) {
            after = (Boolean) en;
        } else if (en != null) {
            String v = String.valueOf(en).trim();
            after = !("false".equalsIgnoreCase(v) || "0".equals(v) || "off".equalsIgnoreCase(v));
        }
        if (after != before) edit.putBoolean(KEY_CLEAN_ENABLED, after);
        Object extra = extras == null ? null : extras.get(KEY_PROTECTED_EXTRA);
        if (extra != null) {
            String[] items = extra instanceof String[] ? (String[]) extra : String.valueOf(extra).split(",");
            Set<String> set = new TreeSet<>();
            for (String item : items) {
                if (item == null) continue;
                String t = item.trim();
                if (!t.isEmpty()) set.add(t);
            }
            edit.putStringSet(KEY_PROTECTED_EXTRA, set);
        }
        edit.apply();
        Set<String> list = protectedExtras();
        Log.i(TAG, "自動清理總開關：" + (before == after ? (after ? "開（未變）" : "關（未變）")
                : (before ? "開" : "關") + " → " + (after ? "開" : "關"))
                + "；額外保護 " + list.size() + " 個" + (list.isEmpty() ? "" : "：" + String.join("、", list))
                + "（adb）");
    }

    // ---- AVDMEM01 回應（交握執行緒呼叫）----

    String json() {
        refreshTopForJson();
        MemLogic.Status s = new MemLogic.Status();
        synchronized (this) {
            s.availMb = availMb;
            s.totalMb = totalMb;
            s.swapTotalMb = swapTotalMb;
            s.swapUsedMb = swapUsedMb;
            s.level = level;
            s.lowMemory = lowMemory;
            s.thresholdMb = thresholdMb;
            s.pollSec = (int) (pollMs / 1000);
        }
        Top t = top;
        if (t != null) {
            s.topNames = t.names;
            s.topMb = t.mb;
            s.topAgeSec = (SystemClock.elapsedRealtime() - t.atMs) / 1000;
            s.topSource = t.source;
        }
        s.dump = hasDumpPermission();
        s.topStatus = s.dump ? topStatus : "noPermission";
        s.overlay = canDrawOverlays();
        s.autoCleanEnabled = autoCleanEnabled();
        CleanLogic.Outcome c = lastClean;
        if (c != null) {
            s.autoCleanLastRunTs = c.wallMs / 1000;
            s.autoCleanLastKilled = c.killed;
            s.autoCleanLastGainMb = c.gainMb;
        }
        long wall = System.currentTimeMillis();
        s.tsSec = wall / 1000;
        return MemLogic.toJson(s, history, wall);
    }
}
