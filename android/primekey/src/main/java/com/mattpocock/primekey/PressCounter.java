package com.mattpocock.primekey;

/**
 * 單按／雙按判定（OpenSpec tv-prime-key D2）。只有狀態、不含計時：計時由呼叫端的 Handler 負責，
 * 所以可以在電腦上用 JUnit 測。
 *
 * <ul>
 *   <li>第一次放開 → {@link #WAIT}：呼叫端排程 {@link PrimeKeyService#DOUBLE_PRESS_MS} 後呼叫 {@link #onTimeout()}。</li>
 *   <li>等待中再放開 → {@link #DOUBLE}：呼叫端取消計時，立即執行雙按。</li>
 *   <li>計時到仍只有一次 → {@link #SINGLE}。</li>
 * </ul>
 * 判定後歸零，雙按後的第三下是新一輪的第一下。只在主執行緒使用。
 */
final class PressCounter {
    static final int NONE = 0;
    static final int WAIT = 1;
    static final int SINGLE = 2;
    static final int DOUBLE = 3;

    private int count;

    /** 按鍵放開一次。回傳 {@link #WAIT} 或 {@link #DOUBLE}。 */
    int onRelease() {
        if (count == 0) {
            count = 1;
            return WAIT;
        }
        count = 0;
        return DOUBLE;
    }

    /** 等待時間到。回傳 {@link #SINGLE}，已經判定過（例如雙按後）則 {@link #NONE}。 */
    int onTimeout() {
        if (count == 1) {
            count = 0;
            return SINGLE;
        }
        return NONE;
    }

    void reset() {
        count = 0;
    }
}
