package com.mattpocock.avd;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;
import java.util.TimeZone;

public class ScreenRecordProfileTest {

    @Test
    public void smallScreenKeepsSizeWhenAlreadyEven() {
        assertArrayEquals(new int[]{720, 1280}, ScreenRecordProfile.outputSize(720, 1280));
    }

    @Test
    public void fullHdPlusIsScaledToLongSide1920() {
        // 1440×3200 → 長邊縮到 1920，短邊 864
        assertArrayEquals(new int[]{864, 1920}, ScreenRecordProfile.outputSize(1440, 3200));
    }

    @Test
    public void landscapeScreenScalesTheWidth() {
        assertArrayEquals(new int[]{1920, 864}, ScreenRecordProfile.outputSize(3200, 1440));
    }

    @Test
    public void oddDimensionsAreRoundedDownToEven() {
        assertArrayEquals(new int[]{864, 1920}, ScreenRecordProfile.outputSize(1080, 2400));
        assertArrayEquals(new int[]{720, 1280}, ScreenRecordProfile.outputSize(721, 1281));
    }

    @Test
    public void tinyOrInvalidSizeStaysAtLeastTwo() {
        assertArrayEquals(new int[]{2, 2}, ScreenRecordProfile.outputSize(0, 0));
        assertArrayEquals(new int[]{2, 2}, ScreenRecordProfile.outputSize(1, 1));
    }

    @Test
    public void bitRateIsClampedBetweenTwoAndSixteenMbps() {
        assertEquals(2_000_000, ScreenRecordProfile.bitRate(160, 120));
        assertEquals(16_000_000, ScreenRecordProfile.bitRate(7680, 4320));
        int mid = ScreenRecordProfile.bitRate(1080, 1920);
        assertTrue(mid > 2_000_000 && mid < 16_000_000);
    }

    @Test
    public void fileNameUsesGivenTimeZone() {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Taipei"));
        c.clear();
        c.set(2026, Calendar.DECEMBER, 15, 16, 30, 45);
        assertEquals("AVD錄影_20261215_163045.mp4",
                ScreenRecordProfile.fileName(c.getTime(), TimeZone.getTimeZone("Asia/Taipei")));
    }

    @Test
    public void fileNameIsZeroPadded() {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(2026, Calendar.JANUARY, 2, 3, 4, 5);
        assertEquals("AVD錄影_20260102_030405.mp4",
                ScreenRecordProfile.fileName(c.getTime(), TimeZone.getTimeZone("UTC")));
    }

    @Test
    public void maxDurationZeroOrNegativeMeansUnlimited() {
        assertEquals(0, ScreenRecordProfile.clampMaxDurationSec(0));
        assertEquals(0, ScreenRecordProfile.clampMaxDurationSec(-30));
    }

    @Test
    public void maxDurationKeepsNormalValuesAndCapsAtTwelveHours() {
        assertEquals(300, ScreenRecordProfile.clampMaxDurationSec(300));
        assertEquals(12 * 3600, ScreenRecordProfile.clampMaxDurationSec(12 * 3600));
        assertEquals(12 * 3600, ScreenRecordProfile.clampMaxDurationSec(99 * 3600));
    }

    @Test
    public void delayIsClampedBetweenZeroAndThirtySeconds() {
        assertEquals(0, ScreenRecordProfile.clampDelaySec(-1));
        assertEquals(5, ScreenRecordProfile.clampDelaySec(5));
        assertEquals(30, ScreenRecordProfile.clampDelaySec(31));
    }

    @Test
    public void onlyHttpAndHttpsUrlsAreAccepted() {
        assertTrue(ScreenRecordProfile.isHttpUrl("https://m.youku.com/video/id_XNDAzNDc0Nzc3Mg==?x=1&y=2"));
        assertTrue(ScreenRecordProfile.isHttpUrl("  HTTP://example.com/a.html  "));
        assertFalse(ScreenRecordProfile.isHttpUrl("javascript:alert(1)"));
        assertFalse(ScreenRecordProfile.isHttpUrl("file:///sdcard/a.html"));
        assertFalse(ScreenRecordProfile.isHttpUrl("content://x"));
        assertFalse(ScreenRecordProfile.isHttpUrl("https://a.com/ b"));
        assertFalse(ScreenRecordProfile.isHttpUrl(""));
        assertFalse(ScreenRecordProfile.isHttpUrl(null));
    }

    @Test
    public void webRecordingUsesUserLimitOrFourHourSafetyCap() {
        assertEquals(600, ScreenRecordProfile.webMaxDurationSec(600));
        assertEquals(4 * 3600, ScreenRecordProfile.webMaxDurationSec(0));
        assertEquals(4 * 3600, ScreenRecordProfile.webMaxDurationSec(-1));
        assertEquals(12 * 3600, ScreenRecordProfile.webMaxDurationSec(99 * 3600));
    }
}
