package com.mattpocock.avd;

import static com.mattpocock.avd.LiveCameraLogic.*;
import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Date;
import java.util.TimeZone;

public class LiveCameraLogicTest {

    @Test
    public void orientationBucketsMatchCameraXMapping() {
        assertEquals(ROTATION_0, rotationForOrientation(0, ROTATION_0));
        assertEquals(ROTATION_270, rotationForOrientation(90, ROTATION_0));
        assertEquals(ROTATION_180, rotationForOrientation(180, ROTATION_0));
        assertEquals(ROTATION_90, rotationForOrientation(270, ROTATION_0));
        assertEquals(ROTATION_0, rotationForOrientation(359, ROTATION_90));
    }

    @Test
    public void unknownOrientationKeepsPrevious() {
        assertEquals(ROTATION_90, rotationForOrientation(ORIENTATION_UNKNOWN, ROTATION_90));
        assertEquals(ROTATION_270, rotationForOrientation(ORIENTATION_UNKNOWN, ROTATION_270));
    }

    @Test
    public void nearBoundaryNeedsExtraTurnBeforeSwitching() {
        // 直拿往右轉到 50°：還在緩衝區內，不換
        assertEquals(ROTATION_0, rotationForOrientation(50, ROTATION_0));
        // 轉過 55°：換成橫向
        assertEquals(ROTATION_270, rotationForOrientation(56, ROTATION_0));
        // 橫拿往回轉到 40°：也還在緩衝區內，維持橫向
        assertEquals(ROTATION_270, rotationForOrientation(40, ROTATION_270));
        assertEquals(ROTATION_0, rotationForOrientation(30, ROTATION_270));
        // 跨過 0° 的另一側
        assertEquals(ROTATION_0, rotationForOrientation(310, ROTATION_0));
        assertEquals(ROTATION_90, rotationForOrientation(300, ROTATION_0));
    }

    @Test
    public void skipsAvdOwnVirtualDisplays() {
        assertTrue(isOwnVirtualDisplay("AVDWebRecord"));
        assertTrue(isOwnVirtualDisplay("AVDScreenRecord"));
        assertFalse(isOwnVirtualDisplay("Xiaomi TV"));
        assertFalse(isOwnVirtualDisplay("Overlay #1"));
        assertFalse(isOwnVirtualDisplay(null));
    }

    @Test
    public void landscapeDetection() {
        assertTrue(isLandscape(ROTATION_90));
        assertTrue(isLandscape(ROTATION_270));
        assertFalse(isLandscape(ROTATION_0));
        assertFalse(isLandscape(ROTATION_180));
    }

    @Test
    public void describesDisplay() {
        assertEquals("電視：Xiaomi TV 1920×1080", describeDisplay("Xiaomi TV", 1920, 1080));
        assertEquals("電視：外接螢幕 1280×720", describeDisplay("  ", 1280, 720));
        assertEquals("電視：外接螢幕", describeDisplay(null, 0, 0));
        assertEquals("電視：Android TV　送出 3840×2160 @30", describeLink("Android TV", 3840, 2160, 30));
        assertEquals("電視：Android TV　送出 1920×1080", describeLink("Android TV", 1920, 1080, 0));
        assertEquals("電視：AVD 鏡頭接收（熱點）", describeLink("", 0, 0, 30));
        assertTrue(isUhd(3840, 2160));
        assertTrue(isUhd(2160, 3840));
        assertTrue(isUhd(4096, 2160));
        assertFalse(isUhd(1920, 1080));
        assertFalse(isUhd(3840, 1644)); // 寬螢幕比例的鏡頭尺寸不算 4K
    }

    @Test
    public void fileNameStartsWithAvdForRecordingList() {
        TimeZone tpe = TimeZone.getTimeZone("Asia/Taipei");
        // 2026-12-17 08:05:09 UTC = 16:05:09 台北
        Date d = new Date(1797494709000L);
        assertEquals("AVD鏡頭_20261217_160509.mp4", fileName(d, tpe));
        assertTrue(fileName(d, tpe).startsWith("AVD"));
    }

    @Test
    public void formatsElapsed() {
        assertEquals("00:00", formatElapsed(-5));
        assertEquals("01:05", formatElapsed(65_400));
        assertEquals("1:00:01", formatElapsed(3_601_000));
    }

    @Test
    public void finishMessages() {
        assertTrue(isSaved(0));
        assertTrue(isSaved(4));
        assertFalse(isSaved(8));
        assertFalse(isSaved(5));
        assertEquals("已存檔：Movies/AVD/a.mp4", finishMessage(0, "a.mp4"));
        assertEquals("已存檔：Movies/AVD/a.mp4（儲存空間不足，已提前停止）", finishMessage(3, "a.mp4"));
        assertEquals("錄影太短或沒有錄到畫面，未存檔", finishMessage(8, "a.mp4"));
        assertEquals("錄影失敗（錯誤碼 6），未存檔", finishMessage(6, "a.mp4"));
    }

    @Test
    public void pickMacroLensPrefersCloseUpMagnification() {
        Lens main = new Lens("0", null, 6.9f, 10f, true, 50f);        // 最近 10cm
        Lens wide = new Lens("0", "3", 2.2f, 25f, false, 8f);         // 最近 4cm，但焦距短，放大少
        Lens tele = new Lens("0", "4", 15f, 10f, false, 50f);         // 長焦近拍：最近 10cm
        Lens fixedMacro = new Lens("5", null, 1.8f, 0f, false, 2f);   // 定焦微距不列入
        assertSame(tele, pickMacroLens(java.util.Arrays.asList(main, wide, tele, fixedMacro)));
        assertSame(main, pickMacroLens(java.util.Arrays.asList(main, wide, fixedMacro)));
        assertNull(pickMacroLens(java.util.Arrays.asList(fixedMacro)));
        assertNull(pickMacroLens(null));
    }

    @Test
    public void pickMacroLensTiePrefersMacroAf() {
        Lens a = new Lens("0", null, 5f, 10f, false, 12f);
        Lens b = new Lens("2", null, 5f, 10f, true, 12f);
        assertSame(b, pickMacroLens(java.util.Arrays.asList(a, b)));
    }

    @Test
    public void describeLensText() {
        assertEquals("鏡頭 0／實體 4：焦距 15.0mm、最近約 10cm、50MP",
                describeLens(new Lens("0", "4", 15f, 10f, false, 50.3f)));
        assertEquals("鏡頭 2：焦距 1.8mm、定焦、2MP、微距對焦",
                describeLens(new Lens("2", null, 1.8f, 0f, true, 2f)));
    }
}
