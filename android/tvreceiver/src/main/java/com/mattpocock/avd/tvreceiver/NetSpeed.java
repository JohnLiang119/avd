package com.mattpocock.avd.tvreceiver;

/**
 * 浮窗的網路下載、上傳速度（OpenSpec tv-overlay-net-speed D1）：速度計算、平滑、格式、/proc/net/dev 解析。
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
}
