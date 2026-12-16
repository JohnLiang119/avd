package com.mattpocock.avd;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 螢幕錄影的純函式：輸出尺寸、位元率與檔名（android-screen-record design.md D1）。
 * 不依賴 Android 框架，可直接以 JUnit 測試。
 */
final class ScreenRecordProfile {

    static final int FRAME_RATE = 30;
    /** 麥克風聲音：單聲道 AAC 128 kbps、44.1 kHz。 */
    static final int AUDIO_BIT_RATE = 128_000;
    static final int AUDIO_SAMPLE_RATE = 44_100;
    /** 影片長邊上限；超過時等比縮小。 */
    static final int MAX_LONG_SIDE = 1920;
    private static final int MIN_BIT_RATE = 2_000_000;
    private static final int MAX_BIT_RATE = 16_000_000;

    /** 時長上限的天花板（12 小時）；0 代表不限。 */
    static final int MAX_DURATION_CEILING_SEC = 12 * 3600;
    /** 開始倒數的天花板（30 秒）。 */
    static final int MAX_DELAY_CEILING_SEC = 30;

    private ScreenRecordProfile() {}

    /** 錄網頁影片的安全上限：使用者沒設時長上限時最多錄 4 小時，免得影片偵測失誤而錄不完。 */
    static final int WEB_DEFAULT_MAX_SEC = 4 * 3600;

    /** 只接受 http／https 網址（錄網頁影片的入口檢查；原生端與前端各檢查一次）。 */
    static boolean isHttpUrl(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.matches("(?i)^https?://[^\\s]+$");
    }

    /** 錄網頁影片使用的時長上限：使用者有設就用，否則用 4 小時的安全上限。 */
    static int webMaxDurationSec(int userMaxSec) {
        int clamped = clampMaxDurationSec(userMaxSec);
        return clamped > 0 ? clamped : WEB_DEFAULT_MAX_SEC;
    }

    /** 時長上限（秒）：負數與 0 視為不限（0），過大夾在 12 小時。 */
    static int clampMaxDurationSec(int seconds) {
        if (seconds <= 0) return 0;
        return Math.min(seconds, MAX_DURATION_CEILING_SEC);
    }

    /** 開始倒數（秒）：負數視為 0，過大夾在 30 秒。 */
    static int clampDelaySec(int seconds) {
        if (seconds <= 0) return 0;
        return Math.min(seconds, MAX_DELAY_CEILING_SEC);
    }

    /**
     * 依螢幕實際像素算出輸出寬高：長邊不超過 {@link #MAX_LONG_SIDE}，且兩邊皆為偶數
     * （H.264 yuv420p 的限制）、至少 2。
     */
    static int[] outputSize(int screenWidth, int screenHeight) {
        int w = Math.max(2, screenWidth);
        int h = Math.max(2, screenHeight);
        int longSide = Math.max(w, h);
        if (longSide > MAX_LONG_SIDE) {
            double scale = (double) MAX_LONG_SIDE / longSide;
            w = (int) Math.round(w * scale);
            h = (int) Math.round(h * scale);
        }
        return new int[]{toEven(w), toEven(h)};
    }

    private static int toEven(int v) {
        int even = v - (v % 2);
        return Math.max(2, even);
    }

    /** 位元率隨像素數調整（約每像素 1/6 bit），夾在 2–16 Mbps。 */
    static int bitRate(int width, int height) {
        long bits = (long) width * height * FRAME_RATE / 6;
        return (int) Math.max(MIN_BIT_RATE, Math.min(MAX_BIT_RATE, bits));
    }

    /** `AVD錄影_20261215_163045.mp4`（以指定時區的時間命名）。 */
    static String fileName(Date date, TimeZone zone) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        fmt.setTimeZone(zone);
        return "AVD錄影_" + fmt.format(date) + ".mp4";
    }
}
