package com.mattpocock.avd;

/** 播放位置記憶的判斷；不依賴 Android，可直接單元測試。 */
final class PlayerResume {
    /** 開頭與結尾這段範圍內不記位置：剛開始或幾乎看完，下次都該從頭播。 */
    static final long EDGE_MS = 10_000L;

    private PlayerResume() {
    }

    /** 回傳下次應從哪裡開始；0 表示從頭。長度未知（小於等於 0）時照目前位置記。 */
    static long positionToSave(long positionMs, long durationMs) {
        if (positionMs < EDGE_MS) return 0;
        if (durationMs > 0 && positionMs > durationMs - EDGE_MS) return 0;
        return positionMs;
    }
}
