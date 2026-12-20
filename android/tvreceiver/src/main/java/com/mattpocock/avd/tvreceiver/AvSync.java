package com.mattpocock.avd.tvreceiver;

/**
 * 影音同步的純邏輯（OpenSpec screen-mirror-av-sync D3、D4），不碰 Android 類別，以 JUnit 測試。
 *
 * 時間都是手機的單調時鐘（微秒）：影格 PTS 與聲音 PTS 取自同一個時鐘，可以直接相減。
 */
final class AvSync {

    /** 影像比聲音早超過這麼多就等。 */
    static final long WAIT_US = 40_000;
    /** 影像比聲音晚超過這麼多就丟。 */
    static final long LATE_US = 100_000;
    /** 差距超過這麼多視為時間基準不一致：不等不丟，收到就顯示。 */
    static final long MISMATCH_US = 1_000_000;

    static final int SHOW = 0;
    static final int WAIT = 1;
    static final int DROP = 2;

    private AvSync() {}

    /** 影格該怎麼處理；clockUs &lt; 0（沒有聲音時鐘）時一律顯示。 */
    static int decide(long framePtsUs, long clockUs) {
        if (clockUs < 0) return SHOW;
        long d = framePtsUs - clockUs;
        if (Math.abs(d) >= MISMATCH_US) return SHOW;
        if (d > WAIT_US) return WAIT;
        if (d < -LATE_US) return DROP;
        return SHOW;
    }

    /**
     * 聲音時鐘：AudioTrack 正在播第 playFrame 格時，對應的手機 PTS（微秒）。
     *
     * segFrames／segPts 是一個環狀紀錄：每次寫入 AudioTrack 時記下「寫入起點是第幾格」與「該批的 PTS」，
     * 依寫入順序排列（從 start 開始共 count 筆）。取起點 ≤ playFrame 的最後一筆，加上格數換算的時間。
     * 找不到（playFrame 比最舊一筆還早）回傳 -1。
     */
    static long ptsAt(long[] segFrames, long[] segPts, int start, int count, long playFrame, int sampleRate) {
        if (count <= 0 || sampleRate <= 0) return -1;
        int cap = segFrames.length;
        for (int k = count - 1; k >= 0; k--) {
            int i = (start + k) % cap;
            if (segFrames[i] <= playFrame) {
                return segPts[i] + (playFrame - segFrames[i]) * 1_000_000L / sampleRate;
            }
        }
        return -1;
    }

    /** 每秒同步統計：影格 PTS − 聲音時鐘（正值＝畫面超前聲音）。 */
    static final class Stats {
        private long sumUs;
        private long minUs = Long.MAX_VALUE;
        private long maxUs = Long.MIN_VALUE;
        private int shown;
        private int late;
        private long maxLateUs;

        synchronized void onShown(long diffUs) {
            sumUs += diffUs;
            minUs = Math.min(minUs, diffUs);
            maxUs = Math.max(maxUs, diffUs);
            shown++;
        }

        synchronized void onLate(long diffUs) {
            late++;
            maxLateUs = Math.max(maxLateUs, -diffUs);
        }

        /**
         * 這一秒的兩行 log（{同步行, 丟格行}），沒有資料的那行為 null；取完歸零。
         * 同步行：「同步 影像-聲音=+12 ms（-5～+30） 影像佇列=3 聲音緩衝=95 ms」。
         */
        synchronized String[] take(int videoQueue, long audioBufferMs) {
            String sync = null;
            if (shown > 0) {
                sync = "同步 影像-聲音=" + signedMs(sumUs / shown) + " ms（" + signedMs(minUs) + "～" + signedMs(maxUs)
                        + "） 影像佇列=" + videoQueue + " 聲音緩衝=" + audioBufferMs + " ms";
            }
            String drop = late > 0 ? "丟格 過期 " + late + " 格（最多 " + Math.round(maxLateUs / 1000.0) + " ms）" : null;
            sumUs = 0;
            minUs = Long.MAX_VALUE;
            maxUs = Long.MIN_VALUE;
            shown = 0;
            late = 0;
            maxLateUs = 0;
            return new String[]{sync, drop};
        }
    }

    static String signedMs(long us) {
        long ms = Math.round(us / 1000.0);
        return (ms > 0 ? "+" : "") + ms;
    }
}
