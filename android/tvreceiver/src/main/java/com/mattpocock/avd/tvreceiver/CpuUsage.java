package com.mattpocock.avd.tvreceiver;

import java.io.BufferedReader;
import java.io.IOException;

/**
 * 浮窗 CPU 使用率的純邏輯（OpenSpec tv-overlay-cpu）：三種來源的解析與計算、文字與顏色。不依賴 Android。
 */
final class CpuUsage {

    private CpuUsage() {
    }

    /** 讀不到：不顯示（不是 0%）。 */
    static final int NONE = -1;
    /** 這個值以下為綠色。 */
    static final int GREEN_MAX = 60;
    /** 這個值以下（61 起）為黃色，以上為紅色。 */
    static final int YELLOW_MAX = 85;

    static boolean valid(int percent) {
        return percent >= 0 && percent <= 100;
    }

    /** 浮窗上的數字，例如 "23%"；讀不到時為空字串（不顯示）。 */
    static String text(int percent) {
        return valid(percent) ? percent + "%" : "";
    }

    /** 60% 以下綠、61～85% 黃、86% 以上紅（與訊號強度同一組顏色）。 */
    static int color(int percent) {
        if (percent <= GREEN_MAX) return NetSpeed.RSSI_COLOR_GOOD;
        if (percent <= YELLOW_MAX) return NetSpeed.RSSI_COLOR_FAIR;
        return NetSpeed.RSSI_COLOR_WEAK;
    }

    /** 忙碌÷總計換算成 0～100 的整數（四捨五入）；總計不是正數或忙碌為負回傳 NONE。 */
    static int percent(long busy, long total) {
        if (total <= 0 || busy < 0) return NONE;
        if (busy >= total) return 100;
        return (int) ((busy * 200 + total) / (total * 2));
    }

    // ---- /proc/stat（D5）----

    static final int STAT_BUSY = 0;
    static final int STAT_TOTAL = 1;

    /**
     * 解析 /proc/stat 第一行「cpu  user nice system idle iowait irq softirq steal …」（所有核心合計，單位 jiffies）。
     * out[STAT_TOTAL] 為前 8 欄總和（guest 已含在 user 內），out[STAT_BUSY] 為總計扣掉 idle 與 iowait。
     * 不是該行或看不懂回傳 false。
     */
    static boolean parseProcStat(String line, long[] out) {
        if (line == null || !line.startsWith("cpu ")) return false;
        String[] f = line.trim().split("\\s+");
        if (f.length < 5) return false;
        int n = Math.min(f.length, 9);
        long total = 0;
        long idle = 0;
        try {
            for (int i = 1; i < n; i++) {
                long v = Long.parseLong(f[i]);
                if (v < 0) return false;
                total += v;
                if (i == 4 || i == 5) idle += v;
            }
        } catch (NumberFormatException e) {
            return false;
        }
        out[STAT_BUSY] = total - idle;
        out[STAT_TOTAL] = total;
        return true;
    }

    // ---- dumpsys cpuinfo（D3）----

    /** 最多讀幾行（每個程序、執行緒各一行）。 */
    static final int DUMP_MAX_LINES = 5_000;
    /** 取樣區間結束超過這麼久就不顯示。 */
    static final long DUMP_MAX_AGE_MS = 10 * 60_000L;

    static final class Dump {
        int percent = NONE;
        /** 取樣區間的起、訖距離查詢當下多久（毫秒）；讀不到為 -1。 */
        long fromAgoMs = -1;
        long toAgoMs = -1;
        /** 這個來源不可用的原因；可用時為 null。 */
        String error;
    }

    /**
     * 讀 dumpsys cpuinfo：取「CPU usage from 250183ms to 12453ms ago」的區間，以及最後一個「% TOTAL:」行行首的數字
     * （例如「23% TOTAL: 12% user + 9% kernel」「3.4% TOTAL: …」，以所有核心的總時間為分母，0～100）。
     * 「Can't find service」「Permission Denial」或沒有 TOTAL 行時，error 說明原因。
     */
    static Dump parseDumpsysCpuinfo(BufferedReader r) throws IOException {
        Dump d = new Dump();
        boolean found = false;
        String line;
        int lines = 0;
        while (lines++ < DUMP_MAX_LINES && (line = r.readLine()) != null) {
            if (line.contains("Can't find service")) {
                d.error = "找不到 cpuinfo 服務（系統不允許一般 App 使用）";
                return d;
            }
            if (line.contains("Permission Denial")) {
                d.error = "權限不足（需要 DUMP 與 PACKAGE_USAGE_STATS）";
                return d;
            }
            if (line.startsWith("CPU usage from ")) parseDumpWindow(line, d);
            int t = line.indexOf("% TOTAL:");
            if (t > 0) {
                int p = parseDumpPercent(line.substring(0, t));
                if (p != NONE) {
                    d.percent = p;
                    found = true;
                }
            }
        }
        if (!found) d.error = "看不懂輸出（沒有 TOTAL 行）";
        return d;
    }

    private static void parseDumpWindow(String line, Dump d) {
        int a = "CPU usage from ".length();
        int mid = line.indexOf("ms to ", a);
        if (mid < 0) return;
        int b = mid + "ms to ".length();
        int end = line.indexOf("ms ago", b);
        if (end < 0) return; // 「ms later」：系統時間往回跳，區間不可信
        try {
            long from = Long.parseLong(line.substring(a, mid).trim());
            long to = Long.parseLong(line.substring(b, end).trim());
            if (to >= 0 && from >= to) {
                d.fromAgoMs = from;
                d.toAgoMs = to;
            }
        } catch (NumberFormatException ignored) {
        }
    }

    private static int parseDumpPercent(String s) {
        try {
            double v = Double.parseDouble(s.trim());
            if (v < 0 || Double.isNaN(v)) return NONE;
            return (int) Math.min(100, Math.round(v));
        } catch (NumberFormatException e) {
            return NONE;
        }
    }

    // ---- 核心閒置統計（D4）----

    /**
     * 以各核心的累計閒置時間推算整機使用率：計入的核心各自為 1 −（閒置增量 ÷ 區間），取平均。
     * 閒置增量超過區間（上一段閒置晚入帳）以區間計；為負（計數被重設）的核心不計。沒有可計的核心回傳 NONE。
     */
    static int idlePercent(long[] baseIdleUs, long[] curIdleUs, boolean[] counted, long windowUs) {
        if (windowUs <= 0) return NONE;
        long busy = 0;
        int cores = 0;
        for (int i = 0; i < counted.length; i++) {
            if (!counted[i]) continue;
            long idle = curIdleUs[i] - baseIdleUs[i];
            if (idle < 0) continue;
            busy += windowUs - Math.min(idle, windowUs);
            cores++;
        }
        return cores == 0 ? NONE : percent(busy, windowUs * cores);
    }

    /**
     * 核心閒置統計的滑動區間（D4）：保留最近 {@link #SNAPSHOTS} 次取樣，以最舊的一次為基準
     * （每 5 秒取樣即最近 10 秒；只有兩次時先用 5 秒）。
     * 計數曾在相鄰兩次取樣之間增加過的核心才計入：從未變動的核心（統計沒有運作或長期離線）無法分辨全忙或全睡。
     */
    static final class IdleWindow {
        static final int SNAPSHOTS = 3;

        private final int cores;
        /** 索引 SNAPSHOTS-1 為最新；有效的是最後 count 個。 */
        private final long[][] idleUs;
        private final long[][] entries;
        private final boolean[][] ok;
        private final long[] atUs = new long[SNAPSHOTS];
        private final boolean[] validated;
        private final boolean[] counted;
        private int count;

        IdleWindow(int cores) {
            this.cores = cores;
            idleUs = new long[SNAPSHOTS][cores];
            entries = new long[SNAPSHOTS][cores];
            ok = new boolean[SNAPSHOTS][cores];
            validated = new boolean[cores];
            counted = new boolean[cores];
        }

        /** 取樣中斷後重新開始：丟掉舊的取樣，已確認的核心保留。 */
        void clear() {
            count = 0;
        }

        int count() {
            return count;
        }

        /**
         * 加入一次取樣：各核心的累計閒置時間（微秒）、進入閒置的累計次數、這次是否讀得到（內容會被複製）。
         * 回傳整機使用率 0～100；只有一次取樣或沒有可計的核心時為 NONE。
         */
        int add(long nowUs, long[] newIdleUs, long[] newEntries, boolean[] newOk) {
            long[] idle = idleUs[0];
            long[] ent = entries[0];
            boolean[] good = ok[0];
            for (int i = 1; i < SNAPSHOTS; i++) {
                idleUs[i - 1] = idleUs[i];
                entries[i - 1] = entries[i];
                ok[i - 1] = ok[i];
                atUs[i - 1] = atUs[i];
            }
            int cur = SNAPSHOTS - 1;
            System.arraycopy(newIdleUs, 0, idle, 0, cores);
            System.arraycopy(newEntries, 0, ent, 0, cores);
            System.arraycopy(newOk, 0, good, 0, cores);
            idleUs[cur] = idle;
            entries[cur] = ent;
            ok[cur] = good;
            atUs[cur] = nowUs;
            if (count < SNAPSHOTS) count++;
            if (count < 2) return NONE;
            int prev = cur - 1;
            int base = SNAPSHOTS - count;
            for (int i = 0; i < cores; i++) {
                if (ok[prev][i] && ok[cur][i]
                        && (entries[cur][i] > entries[prev][i] || idleUs[cur][i] > idleUs[prev][i])) {
                    validated[i] = true;
                }
                counted[i] = validated[i] && ok[base][i] && ok[cur][i];
            }
            return idlePercent(idleUs[base], idleUs[cur], counted, atUs[cur] - atUs[base]);
        }
    }
}
