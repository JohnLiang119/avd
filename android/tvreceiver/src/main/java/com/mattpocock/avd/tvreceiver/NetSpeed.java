package com.mattpocock.avd.tvreceiver;

import java.io.BufferedReader;
import java.io.IOException;

/**
 * 浮窗的網路下載、上傳速度（OpenSpec tv-overlay-net-speed D1）：速度計算、平滑、格式、/proc/net/dev 解析；
 * 以及連線名稱的整理（tv-overlay-net-name D1）。
 * 不引用 android.*，以 JUnit 測試；讀取計數器與計時在 {@link MemMonitor}。只在監控執行緒使用。
 */
final class NetSpeed {

    /** 取樣間隔；速度用實際經過時間計算，不假設剛好 1 秒。 */
    static final long POLL_MS = 1_000;
    /** 1 MB = 1,048,576 bytes（與記憶體的 MB 相同）。 */
    static final double BYTES_PER_MB = 1024.0 * 1024.0;
    /** 數字上限：不超出以「99.9」為準的固定寬度。 */
    static final int MAX_WHOLE = 999;
    /** 兩個計數器都讀不到時顯示的數字。 */
    static final String UNAVAILABLE = "--";

    private boolean hasBase;
    private long baseRx;
    private long baseTx;
    private long baseMs;
    /** 上一次的原始速度（MB/s），沒有時為 -1。 */
    private double lastDown = -1;
    private double lastUp = -1;
    private double down;
    private double up;

    /** 重設基準（開始取樣、換取樣來源時）：下一次只記基準，顯示 0。 */
    void reset() {
        hasBase = false;
        lastDown = -1;
        lastUp = -1;
        down = 0;
        up = 0;
    }

    /**
     * 一次取樣：rx／tx 為累計位元組，nowMs 為 elapsedRealtime。第一次只記基準。
     * 某個方向的計數器變小（歸零、網路重啟）時，該方向這次為 0 並清掉平滑紀錄；另一方向不受影響。
     */
    void update(long rx, long tx, long nowMs) {
        if (!hasBase) {
            hasBase = true;
            baseRx = rx;
            baseTx = tx;
            baseMs = nowMs;
            down = 0;
            up = 0;
            return;
        }
        long dt = nowMs - baseMs;
        if (dt <= 0) return;
        double rd = rate(rx - baseRx, dt);
        double ru = rate(tx - baseTx, dt);
        baseRx = rx;
        baseTx = tx;
        baseMs = nowMs;
        if (rd < 0) {
            lastDown = -1;
            down = 0;
        } else {
            down = lastDown < 0 ? rd : (lastDown + rd) / 2;
            lastDown = rd;
        }
        if (ru < 0) {
            lastUp = -1;
            up = 0;
        } else {
            up = lastUp < 0 ? ru : (lastUp + ru) / 2;
            lastUp = ru;
        }
    }

    /** MB/s；位元組變少回傳 -1。 */
    private static double rate(long bytes, long dtMs) {
        return bytes < 0 ? -1 : bytes * 1000.0 / dtMs / BYTES_PER_MB;
    }

    /** 顯示用的下載速度（最近 2 次平均，MB/s）。 */
    double downMbps() {
        return down;
    }

    double upMbps() {
        return up;
    }

    /** 「0.0」「1.2」「12」：小於 0.1 為 0.0；四捨五入到一位小數，≥ 10 改顯示整數；最多 999。 */
    static String format(double mbps) {
        if (!(mbps >= 0.1)) return "0.0"; // 含 NaN
        long tenths = Math.round(mbps * 10);
        if (tenths < 100) return (tenths / 10) + "." + (tenths % 10);
        return String.valueOf(Math.min(MAX_WHOLE, Math.round(mbps)));
    }

    /**
     * 解析 /proc/net/dev：加總所有介面（排除 lo）的接收與傳送位元組，out[0] 為接收、out[1] 為傳送。
     * 只看含「:」的行（表頭沒有）；冒號後第 1 欄為接收位元組、第 9 欄為傳送位元組。沒有任何介面回傳 false。
     * 直接解析位元組，不配置字串。
     */
    static boolean parseNetDev(byte[] buf, int n, long[] out) {
        long rx = 0;
        long tx = 0;
        int interfaces = 0;
        int i = 0;
        while (i < n) {
            int end = i;
            while (end < n && buf[end] != '\n') end++;
            int colon = -1;
            for (int k = i; k < end; k++) {
                if (buf[k] == ':') {
                    colon = k;
                    break;
                }
            }
            if (colon > 0 && !isLoopback(buf, i, colon)) {
                long r = -1;
                long t = -1;
                int field = 0;
                int k = colon + 1;
                while (k < end && field <= 8) {
                    while (k < end && (buf[k] == ' ' || buf[k] == '\t')) k++;
                    if (k >= end) break;
                    long v = 0;
                    boolean digits = false;
                    while (k < end && buf[k] >= '0' && buf[k] <= '9') {
                        v = v * 10 + (buf[k] - '0');
                        digits = true;
                        k++;
                    }
                    if (!digits) break; // 看不懂的行略過
                    if (field == 0) r = v;
                    if (field == 8) t = v;
                    field++;
                }
                if (r >= 0 && t >= 0) {
                    rx += r;
                    tx += t;
                    interfaces++;
                }
            }
            i = end + 1;
        }
        if (interfaces == 0) return false;
        out[0] = rx;
        out[1] = tx;
        return true;
    }

    /** 冒號前（去掉前後空白）是否為「lo」。 */
    private static boolean isLoopback(byte[] buf, int from, int colon) {
        int a = from;
        int b = colon;
        while (a < b && buf[a] == ' ') a++;
        while (b > a && buf[b - 1] == ' ') b--;
        return b - a == 2 && buf[a] == 'l' && buf[a + 1] == 'o';
    }

    // ---- 連線名稱（tv-overlay-net-name D1）----

    /** 與 ConnectivityManager.TYPE_* 相同的數值（此類不引用 android.*）。 */
    static final int TYPE_MOBILE = 0;
    static final int TYPE_WIFI = 1;
    static final int TYPE_WIMAX = 6;
    static final int TYPE_BLUETOOTH = 7;
    static final int TYPE_ETHERNET = 9;
    static final int TYPE_VPN = 17;

    static final String NAME_DISCONNECTED = "未連線";
    static final String NAME_WIFI = "Wi-Fi";
    static final String NAME_ETHERNET = "有線網路";
    static final String NAME_MOBILE = "行動網路";
    static final String NAME_VPN = "VPN";
    static final String NAME_OTHER = "網路";

    /**
     * SSID 整理：去掉前後空白與成對的引號；null、空字串、「&lt;unknown ssid&gt;」、「0x」（隱藏網路）回傳 null。
     * 沒有引號的（非 UTF-8 的 SSID 會是十六進位）原樣回傳。
     */
    static String cleanSsid(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.length() >= 2 && s.charAt(0) == '"' && s.charAt(s.length() - 1) == '"') {
            s = s.substring(1, s.length() - 1);
        }
        if (s.isEmpty() || "<unknown ssid>".equalsIgnoreCase(s) || "0x".equalsIgnoreCase(s)) return null;
        return s;
    }

    /**
     * 浮窗顯示的連線名稱：沒有連線「未連線」；Wi-Fi 依序用 extraInfo（Android 9 為 SSID）、WifiInfo 的 SSID，
     * 都取不到為「Wi-Fi」；有線「有線網路」；行動網路「行動網路」；VPN「VPN」；其他「網路」。
     */
    static String connectionName(boolean connected, int type, String extraInfo, String wifiSsid) {
        if (!connected) return NAME_DISCONNECTED;
        switch (type) {
            case TYPE_WIFI: {
                String ssid = cleanSsid(extraInfo);
                if (ssid == null) ssid = cleanSsid(wifiSsid);
                return ssid != null ? ssid : NAME_WIFI;
            }
            case TYPE_ETHERNET:
                return NAME_ETHERNET;
            case TYPE_VPN:
                return NAME_VPN;
            case TYPE_BLUETOOTH:
            case TYPE_WIMAX:
                return NAME_OTHER;
            default:
                // TYPE_MOBILE 與 MMS／SUPL／DUN／HIPRI（2～5）、FOTA／IMS／CBS（10～12）、IA／EMERGENCY（14、15）
                return type == TYPE_MOBILE || type >= 2 && type <= 5 || type >= 10 && type <= 12 || type == 14
                        || type == 15 ? NAME_MOBILE : NAME_OTHER;
        }
    }

    // ---- Wi-Fi 訊號強度（tv-overlay-wifi-rssi D2）----

    /** WifiInfo.INVALID_RSSI：讀不到。 */
    static final int RSSI_INVALID = -127;
    /** 不是 Wi-Fi（有線、未連線）或讀取失敗：不顯示。 */
    static final int RSSI_NONE = Integer.MIN_VALUE;
    /** 這個值以上為綠色。 */
    static final int RSSI_GOOD = -60;
    /** 這個值以上（到 -61）為黃色，以下為紅色。 */
    static final int RSSI_FAIR = -75;
    static final int RSSI_COLOR_GOOD = 0xFF22C55E;
    static final int RSSI_COLOR_FAIR = 0xFFFACC15;
    static final int RSSI_COLOR_WEAK = 0xFFEF4444;

    /** 有效的 RSSI：-127（無效）與 0 以上（不可能的值）都不算。 */
    static boolean rssiValid(int rssi) {
        return rssi > RSSI_INVALID && rssi < 0;
    }

    /** 浮窗上的文字，例如 "-63"；無效時為空字串（不顯示）。 */
    static String rssiText(int rssi) {
        return rssiValid(rssi) ? String.valueOf(rssi) : "";
    }

    /** -60 以上綠、-61～-75 黃、-76 以下紅。 */
    static int rssiColor(int rssi) {
        if (rssi >= RSSI_GOOD) return RSSI_COLOR_GOOD;
        if (rssi >= RSSI_FAIR) return RSSI_COLOR_FAIR;
        return RSSI_COLOR_WEAK;
    }

    /** dumpsys wifi 最多讀幾行（mWifiInfo 在狀態機紀錄之後，可能有數千行）。 */
    static final int DUMP_WIFI_MAX_LINES = 50_000;

    /**
     * 讀 dumpsys wifi，取第一個「mWifiInfo SSID: F8, BSSID: …, Supplicant state: COMPLETED, …」的 SSID
     * （tv-overlay-wifi-ssid D2）。Android 9 不加引號，新版可能加引號，都交給 {@link #cleanSsid}。
     * 讀到該行就回傳（呼叫端隨即結束 dumpsys）；權限不足、找不到或為 &lt;unknown ssid&gt; 回傳 null。
     */
    static String parseDumpsysWifiSsid(BufferedReader reader) throws IOException {
        String line;
        int lines = 0;
        while ((line = reader.readLine()) != null && lines++ < DUMP_WIFI_MAX_LINES) {
            if (line.contains("Permission Denial") || line.contains("Can't find service")) return null;
            String t = line.trim();
            if (!t.startsWith("mWifiInfo ")) continue;
            int start = t.indexOf("SSID: "); // 第一個是 SSID，不是後面的 BSSID
            if (start < 0) return null;
            start += 6;
            int end = t.indexOf(", BSSID:", start);
            if (end < 0) end = t.indexOf(',', start);
            return cleanSsid(end < 0 ? t.substring(start) : t.substring(start, end));
        }
        return null;
    }
}
