package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.*;

import com.mattpocock.avd.camstream.CamStream;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MemLogicTest {

    /** Android 9 電視上 /proc/meminfo 的開頭（實際約 45 行）。 */
    private static final String MEMINFO = "MemTotal:        1875432 kB\n"
            + "MemFree:           50176 kB\n"
            + "MemAvailable:     435200 kB\n"
            + "Buffers:            8120 kB\n"
            + "Cached:           402312 kB\n"
            + "SwapCached:         3456 kB\n"
            + "Active:           812345 kB\n"
            + "Inactive:         401234 kB\n"
            + "SwapTotal:        524284 kB\n"
            + "SwapFree:         401404 kB\n"
            + "Dirty:                12 kB\n"
            + "VmallocTotal:   245760 kB\n";

    private static long[] parse(String text) {
        byte[] buf = new byte[4096];
        byte[] src = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(src, 0, buf, 0, src.length);
        long[] out = new long[4];
        MemLogic.parseMeminfo(buf, src.length, out);
        return out;
    }

    @Test
    public void magicIsEightBytesAndDiffersFromCamera() {
        assertEquals(CamStream.MAGIC.length, MemLogic.MAGIC.length);
        assertEquals("AVDMEM01", new String(MemLogic.MAGIC, StandardCharsets.US_ASCII));
        assertFalse(Arrays.equals(CamStream.MAGIC, MemLogic.MAGIC));
    }

    @Test
    public void parsesMeminfoFields() {
        byte[] buf = new byte[4096];
        byte[] src = MEMINFO.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(src, 0, buf, 0, src.length);
        long[] out = new long[4];
        assertEquals(4, MemLogic.parseMeminfo(buf, src.length, out));
        assertEquals(1875432, out[MemLogic.MEM_TOTAL]);
        assertEquals(435200, out[MemLogic.MEM_AVAILABLE]);
        assertEquals(524284, out[MemLogic.SWAP_TOTAL]);
        assertEquals(401404, out[MemLogic.SWAP_FREE]);
        // 1875432 kB → 1831 MB；435200 kB → 425 MB
        assertEquals(1831, out[MemLogic.MEM_TOTAL] / 1024);
        assertEquals(425, out[MemLogic.MEM_AVAILABLE] / 1024);
    }

    @Test
    public void missingFieldsAreMinusOneAndBufferReuseResets() {
        long[] out = parse("MemTotal: 1000 kB\nMemFree: 10 kB\n");
        assertEquals(1000, out[MemLogic.MEM_TOTAL]);
        assertEquals(-1, out[MemLogic.MEM_AVAILABLE]);
        assertEquals(-1, out[MemLogic.SWAP_TOTAL]);
        assertEquals(-1, out[MemLogic.SWAP_FREE]);
    }

    @Test
    public void ignoresBytesBeyondLength() {
        byte[] buf = new byte[4096];
        byte[] src = MEMINFO.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(src, 0, buf, 0, src.length);
        long[] out = new long[4];
        int len = MEMINFO.indexOf("Buffers:"); // 只讀到 MemAvailable 那行
        assertEquals(2, MemLogic.parseMeminfo(buf, len, out));
        assertEquals(435200, out[MemLogic.MEM_AVAILABLE]);
        assertEquals(-1, out[MemLogic.SWAP_TOTAL]);
    }

    @Test
    public void rawLevelBoundaries() {
        assertEquals(MemLogic.GREEN, MemLogic.rawLevel(1000));
        assertEquals(MemLogic.GREEN, MemLogic.rawLevel(500));
        assertEquals(MemLogic.YELLOW, MemLogic.rawLevel(499));
        assertEquals(MemLogic.YELLOW, MemLogic.rawLevel(300));
        assertEquals(MemLogic.RED, MemLogic.rawLevel(299));
        assertEquals(MemLogic.RED, MemLogic.rawLevel(0));
    }

    @Test
    public void firstSampleSetsLevelAndWorseningIsImmediate() {
        MemLogic.LevelTracker t = new MemLogic.LevelTracker();
        assertEquals(-1, t.level());
        assertEquals(MemLogic.GREEN, t.update(800, 0));
        assertEquals(MemLogic.YELLOW, t.update(450, 1000)); // 不等 10 秒
        assertEquals(MemLogic.RED, t.update(280, 2000));
        MemLogic.LevelTracker t2 = new MemLogic.LevelTracker();
        t2.update(900, 0);
        assertEquals(MemLogic.RED, t2.update(250, 100)); // 綠直接到紅
    }

    @Test
    public void recoveryNeedsMarginAndHold() {
        MemLogic.LevelTracker t = new MemLogic.LevelTracker();
        t.update(450, 0); // 黃
        assertEquals(MemLogic.YELLOW, t.update(520, 5_000));  // 未滿 10 秒
        assertEquals(MemLogic.YELLOW, t.update(520, 20_000)); // 滿 10 秒但未達 530
        assertEquals(MemLogic.GREEN, t.update(530, 25_000));
    }

    @Test
    public void recoveryWaitsForHoldEvenWithLargeMargin() {
        MemLogic.LevelTracker t = new MemLogic.LevelTracker();
        t.update(280, 0); // 紅
        assertEquals(MemLogic.RED, t.update(900, 9_999));
        assertEquals(MemLogic.GREEN, t.update(900, 10_000)); // 一次跳回綠
    }

    @Test
    public void recoveryStepsOnlyAsFarAsMarginAllows() {
        MemLogic.LevelTracker t = new MemLogic.LevelTracker();
        t.update(280, 0); // 紅
        assertEquals(MemLogic.RED, t.update(320, 15_000));    // 未達 330
        assertEquals(MemLogic.YELLOW, t.update(340, 20_000)); // 紅 → 黃
        assertEquals(MemLogic.YELLOW, t.update(510, 25_000)); // 黃才維持 5 秒，且未達 530
        assertEquals(MemLogic.GREEN, t.update(540, 30_000));
    }

    @Test
    public void noFlickerNearThreshold() {
        MemLogic.LevelTracker t = new MemLogic.LevelTracker();
        t.update(490, 0); // 黃
        int[] samples = {505, 495, 515, 499, 520, 510, 525, 501, 529};
        long now = 0;
        for (int s : samples) {
            now += 5_000;
            assertEquals("可用 " + s, MemLogic.YELLOW, t.update(s, now));
        }
        MemLogic.LevelTracker r = new MemLogic.LevelTracker();
        r.update(290, 0); // 紅
        int[] near300 = {305, 295, 310, 299, 325, 301, 329};
        now = 0;
        for (int s : near300) {
            now += 5_000;
            assertEquals("可用 " + s, MemLogic.RED, r.update(s, now));
        }
    }

    @Test
    public void worseningResetsHoldTimer() {
        MemLogic.LevelTracker t = new MemLogic.LevelTracker();
        t.update(450, 0);       // 黃
        t.update(290, 60_000);  // 紅（重新計時）
        assertEquals(MemLogic.RED, t.update(400, 65_000));
        assertEquals(MemLogic.YELLOW, t.update(400, 70_000));
    }

    @Test
    public void pollIntervals() {
        assertEquals(5_000, MemLogic.pollInterval(false, false));
        assertEquals(10_000, MemLogic.pollInterval(false, true));
        assertEquals(30_000, MemLogic.pollInterval(true, false));
        assertEquals(30_000, MemLogic.pollInterval(true, true));
    }

    @Test
    public void shiftsStayWithinFourDpAndCycle() {
        assertTrue(MemLogic.shiftCount() > 1);
        assertEquals(0, MemLogic.shiftDx(0));
        assertEquals(0, MemLogic.shiftDy(0));
        for (int i = -20; i < 40; i++) {
            assertTrue(Math.abs(MemLogic.shiftDx(i)) <= 4);
            assertTrue(Math.abs(MemLogic.shiftDy(i)) <= 4);
            assertEquals(MemLogic.shiftDx(i), MemLogic.shiftDx(i + MemLogic.shiftCount()));
        }
    }

    // ---- dumpsys meminfo ----

    private static final String DUMPSYS = "Applications Memory Usage (in Kilobytes):\n"
            + "Uptime: 1234567 Realtime: 1234567\n"
            + "\n"
            + "Total PSS by process:\n"
            + "    187,234K: system (pid 1023)\n"
            + "    121,000K: com.hgtv.star (pid 4567 / activities)\n"
            + "    118,123K: com.netflix.ninja (pid 2345 / activities)\n"
            + "     60,512K: surfaceflinger (pid 312)\n"
            + "     58,000K: /vendor/bin/hw/android.hardware.media.omx@1.0-service (pid 400)\n"
            + "     55,000K: com.mitv.tvhome:remote (pid 1500)\n"
            + "     26,100K: com.mattpocock.avd.tvreceiver (pid 3000)\n"
            + "\n"
            + "Total PSS by OOM adjustment:\n"
            + "    300,000K: Native\n"
            + "        60,512K: surfaceflinger (pid 312)\n";

    @Test
    public void parsesTopUserProcesses() throws Exception {
        MemLogic.TopResult r = MemLogic.parseTopPss(new BufferedReader(new StringReader(DUMPSYS)), 3);
        assertTrue(r.foundSection);
        assertFalse(r.denied);
        assertEquals(3, r.entries.size());
        assertEquals("com.hgtv.star", r.entries.get(0).name);
        assertEquals(118, r.entries.get(0).mb);
        assertEquals("com.netflix.ninja", r.entries.get(1).name);
        assertEquals(115, r.entries.get(1).mb);
        assertEquals("com.mitv.tvhome:remote", r.entries.get(2).name);
        assertEquals(53, r.entries.get(2).mb);
    }

    @Test
    public void stopsAtEndOfSection() throws Exception {
        MemLogic.TopResult r = MemLogic.parseTopPss(new BufferedReader(new StringReader(DUMPSYS)), 10);
        assertEquals(4, r.entries.size()); // 不讀到「by OOM adjustment」
        assertEquals("com.mattpocock.avd.tvreceiver", r.entries.get(3).name);
    }

    @Test
    public void detectsPermissionDenial() throws Exception {
        String out = "Permission Denial: can't dump meminfo from from pid=3000, uid=10050 due to missing "
                + "android.permission.DUMP permission\n";
        MemLogic.TopResult r = MemLogic.parseTopPss(new BufferedReader(new StringReader(out)), 3);
        assertTrue(r.denied);
        assertTrue(r.denialLine.contains("android.permission.DUMP"));
        assertTrue(r.entries.isEmpty());
    }

    @Test
    public void missingSectionGivesNothing() throws Exception {
        MemLogic.TopResult r = MemLogic.parseTopPss(new BufferedReader(new StringReader("Can't find service: meminfo\n")), 3);
        assertFalse(r.foundSection);
        assertFalse(r.denied);
        assertTrue(r.entries.isEmpty());
    }

    @Test
    public void detectsMissingService() throws Exception {
        String out = "Can't find service: meminfo\n";
        MemLogic.TopResult r = MemLogic.parseTopPss(new BufferedReader(new StringReader(out)), 3);
        assertTrue(r.serviceMissing);
        assertFalse(r.denied);
        assertTrue(r.entries.isEmpty());
    }

    /** Android 9 `dumpsys activity oom` 的節錄（dumpProcessOomList，inclDetails）。 */
    private static final String OOM = "ACTIVITY MANAGER OOM ADJUSTMENTS (dumpsys activity oom)\n"
            + "  OOM levels:\n"
            + "    -900: SYSTEM_ADJ (   73,728K)\n"
            + "       0: FOREGROUND_APP_ADJ (   73,728K)\n"
            + "\n"
            + "  Process OOM control (40 total, non-act at 2, non-svc at 2):\n"
            + "    PERS #39: sys    F/ /PER  LCM  t: 0 1023:system/1000 (fixed)\n"
            + "        oom: max=-900 curRaw=-900 setRaw=-900 cur=-900 set=-900\n"
            + "        state: cur=PER  set=PER  lastPss=180MB lastSwapPss=0.00 lastCachedPss=0.00\n"
            + "        cached=false empty=false hasAboveClient=false\n"
            + "    Proc # 0: fore   T /A/TOP  LCM  t: 0 4567:com.hgtv.star/u0a50 (top-activity)\n"
            + "        oom: max=1001 curRaw=0 setRaw=0 cur=0 set=0\n"
            + "        state: cur=TOP  set=TOP  lastPss=118MB lastSwapPss=0.00 lastCachedPss=0.00\n"
            + "        cached=false empty=false hasAboveClient=false\n"
            + "    Proc #12: cch+ 5 B/ /CEM  trm: 0 2345:com.netflix.ninja/u0a61 (cch-act)\n"
            + "        oom: max=1001 curRaw=905 setRaw=905 cur=905 set=905\n"
            + "        state: cur=CEM  set=CEM  lastPss=1,2GB lastSwapPss=0.00 lastCachedPss=1,2GB\n"
            + "    Proc # 3: vis    F/ /BFGS trm: 0 1500:com.mitv.tvhome:remote/u0a20 (service)\n"
            + "        state: cur=BFGS set=BFGS lastPss=53MB lastSwapPss=0.00 lastCachedPss=0.00\n"
            + "    Proc # 4: prcp   B/ /FGS  trm: 0 3000:com.mattpocock.avd.tvreceiver/u0a90 (fg-service)\n"
            + "        state: cur=FGS  set=FGS  lastPss=26MB lastSwapPss=0.00 lastCachedPss=0.00\n"
            + "    Proc # 5: svc    B/ /SVC  trm: 0 3100:com.example.nopss/u0a91 (started-services)\n"
            + "    Proc # 6: svc    B/ /SVC  trm: 0 3200:com.example.small/u0a92 (started-services)\n"
            + "        state: cur=SVC  set=SVC  lastPss=850KB lastSwapPss=0.00 lastCachedPss=0.00\n"
            + "  mHomeProcess: ProcessRecord{abc 1500:com.mitv.tvhome/u0a20}\n";

    @Test
    public void parsesOomFallbackSortedByLastPss() throws Exception {
        MemLogic.TopResult r = MemLogic.parseTopOom(new BufferedReader(new StringReader(OOM)), 3);
        assertTrue(r.foundSection);
        assertFalse(r.denied);
        assertEquals(3, r.entries.size());
        assertEquals("com.netflix.ninja", r.entries.get(0).name);
        assertEquals(1228, r.entries.get(0).mb); // 1,2GB（逗號小數）＝1228.8 MB，與其他數值一樣捨去
        assertEquals("com.hgtv.star", r.entries.get(1).name);
        assertEquals(118, r.entries.get(1).mb);
        assertEquals("com.mitv.tvhome:remote", r.entries.get(2).name);
        assertEquals(53, r.entries.get(2).mb);
    }

    @Test
    public void oomFallbackSkipsProcessesWithoutPssAndSystem() throws Exception {
        MemLogic.TopResult r = MemLogic.parseTopOom(new BufferedReader(new StringReader(OOM)), 20);
        assertEquals(5, r.entries.size()); // 不含 system、沒有 lastPss 的 com.example.nopss
        for (MemLogic.TopEntry e : r.entries) {
            assertNotEquals("system", e.name);
            assertNotEquals("com.example.nopss", e.name);
        }
        assertEquals("com.example.small", r.entries.get(4).name);
        assertEquals(0, r.entries.get(4).mb);
    }

    @Test
    public void oomFallbackDetectsDenial() throws Exception {
        String out = "Permission Denial: can't dump ActivityManager from from pid=3000, uid=10090 "
                + "due to missing android.permission.PACKAGE_USAGE_STATS permission\n";
        MemLogic.TopResult r = MemLogic.parseTopOom(new BufferedReader(new StringReader(out)), 3);
        assertTrue(r.denied);
        assertTrue(r.entries.isEmpty());
    }

    @Test
    public void parsesSizeValues() {
        assertEquals(118 * 1024, MemLogic.parseSizeKb("lastPss=118MB x", 8));
        assertEquals(Math.round(1.2 * 1024 * 1024), MemLogic.parseSizeKb("1.2GB", 0));
        assertEquals(Math.round(1.2 * 1024 * 1024), MemLogic.parseSizeKb("1,2GB", 0));
        assertEquals(850, MemLogic.parseSizeKb("850KB", 0));
        assertEquals(0, MemLogic.parseSizeKb("0.00 lastSwapPss", 0));
        assertEquals(-1, MemLogic.parseSizeKb("abc", 0));
        assertEquals(-1, MemLogic.parseSizeKb("12XB", 0));
    }

    @Test
    public void parsesTopLineVariants() {
        MemLogic.TopEntry e = MemLogic.parseTopLine("118,123K: com.netflix.ninja (pid 2345 / activities)");
        assertEquals("com.netflix.ninja", e.name);
        assertEquals(115, e.mb);
        e = MemLogic.parseTopLine("118.123K: com.foo (pid 1)"); // 以 . 為千分位的語系
        assertEquals(115, e.mb);
        e = MemLogic.parseTopLine("2,048K: com.bar (pid 9)                         (    1,024K in swap)");
        assertEquals("com.bar", e.name);
        assertEquals(2, e.mb);
        e = MemLogic.parseTopLine("1,024K: com.nopid");
        assertEquals("com.nopid", e.name);
        assertNull(MemLogic.parseTopLine("Total PSS by process:"));
        assertNull(MemLogic.parseTopLine("abcK: com.foo (pid 1)"));
        assertNull(MemLogic.parseTopLine("K: com.foo"));
    }

    @Test
    public void userProcessFilter() {
        assertTrue(MemLogic.isUserProcess("com.hgtv.star"));
        assertTrue(MemLogic.isUserProcess("com.netflix.ninja:service"));
        assertFalse(MemLogic.isUserProcess("system"));
        assertFalse(MemLogic.isUserProcess("surfaceflinger"));
        assertFalse(MemLogic.isUserProcess("/vendor/bin/hw/android.hardware.media.omx@1.0-service"));
        assertFalse(MemLogic.isUserProcess(null));
    }

    @Test
    public void labels() {
        assertEquals("com.netflix.ninja", MemLogic.packageOf("com.netflix.ninja:service"));
        assertEquals("com.hgtv.star", MemLogic.packageOf("com.hgtv.star"));
    }

    // ---- 浮窗只顯示顏色（tv-memory-overlay-dot D1）----

    @Test
    public void overlayDotColorsShareGreenAlpha() {
        assertEquals(0x8022C55E, MemLogic.overlayDotColor(MemLogic.GREEN)); // 與 v1.0.178 的綠點相同
        assertEquals(MemLogic.DOT_YELLOW, MemLogic.overlayDotColor(MemLogic.YELLOW));
        assertEquals(MemLogic.DOT_RED, MemLogic.overlayDotColor(MemLogic.RED));
        assertEquals(MemLogic.DOT_GREEN, MemLogic.overlayDotColor(-1)); // 尚未取樣
        // 三種顏色透明度相同（alpha 0.5），只有顏色不同
        int alpha = MemLogic.DOT_GREEN >>> 24;
        assertEquals(0x80, alpha);
        assertEquals(alpha, MemLogic.DOT_YELLOW >>> 24);
        assertEquals(alpha, MemLogic.DOT_RED >>> 24);
        assertEquals(0xFACC15, MemLogic.DOT_YELLOW & 0xFFFFFF); // 色相同原膠囊底色
        assertEquals(0xDC2626, MemLogic.DOT_RED & 0xFFFFFF);
    }

    @Test
    public void overlayClockIsTwelveHourWithoutLeadingZero() {
        long h = 3_600_000L;
        long m = 60_000L;
        assertEquals("12:00", MemLogic.overlayClock(0, 0));              // 午夜
        assertEquals("12:05", MemLogic.overlayClock(5 * m, 0));
        assertEquals("9:00", MemLogic.overlayClock(9 * h, 0));           // 小時不補零
        assertEquals("11:59", MemLogic.overlayClock(11 * h + 59 * m, 0));
        assertEquals("12:30", MemLogic.overlayClock(12 * h + 30 * m, 0)); // 中午
        assertEquals("1:07", MemLogic.overlayClock(13 * h + 7 * m, 0));
        assertEquals("11:59", MemLogic.overlayClock(23 * h + 59 * m + 59_999, 0)); // 秒不進位
        // 時區偏移：UTC 07:07 在 UTC+8 是 15:07；跨日
        assertEquals("3:07", MemLogic.overlayClock(7 * h + 7 * m, 8 * h));
        assertEquals("12:10", MemLogic.overlayClock(16 * h + 10 * m, 8 * h));
        // 負偏移與 1970 年以前的時間
        assertEquals("7:00", MemLogic.overlayClock(0, -5 * h));
        assertEquals("11:59", MemLogic.overlayClock(-1, 0));
        // 實際日期：2026-12-22 15:07:30 UTC+8
        assertEquals("3:07", MemLogic.overlayClock(1_797_923_250_000L, 8 * h));
    }

    @Test
    public void overlayDateIsZeroPaddedGregorian() {
        long tw = 8 * 3_600_000L;
        assertEquals("2026/12/22", MemLogic.overlayDate(1_797_923_250_000L, tw)); // 2026-12-22 15:07:30（UTC+8）
        assertEquals("1970/01/01", MemLogic.overlayDate(0, 0));
        assertEquals("1969/12/31", MemLogic.overlayDate(-1, 0));
        assertEquals("2003/04/01", MemLogic.overlayDate(1_049_126_400_000L, tw)); // 2003-04-01 00:00（UTC+8）
        // 跨年：UTC 2026-12-31 16:00 在 UTC+8 已是 2027/01/01，在 UTC 仍是 2026/12/31
        long newYear = 1_798_732_800_000L;
        assertEquals("2027/01/01", MemLogic.overlayDate(newYear, tw));
        assertEquals("2026/12/31", MemLogic.overlayDate(newYear, 0));
        assertEquals("2024/02/29", MemLogic.overlayDate(1_709_164_800_000L, 0)); // 閏日
    }

    @Test
    public void overlayWeekdayRequestedDates() {
        long tw = 8 * 3_600_000L;
        assertEquals('五', MemLogic.overlayWeekday(1_798_128_000_000L, tw)); // 2026-12-25 00:00（UTC+8）
        assertEquals('日', MemLogic.overlayWeekday(1_798_300_800_000L, tw)); // 2026-12-27 00:00（UTC+8）
        assertEquals('五', MemLogic.overlayWeekday(1_798_732_800_000L, tw)); // 2027-01-01 00:00（UTC+8）
        assertEquals('四', MemLogic.overlayWeekday(0, 0)); // 1970-01-01
        assertEquals('三', MemLogic.overlayWeekday(-1, 0)); // 1969-12-31 23:59:59.999
    }

    @Test
    public void overlayWeekdayChangesWithDateAtMidnight() {
        long tw = 8 * 3_600_000L;
        long midnight = 1_798_732_800_000L; // 2027-01-01 00:00（UTC+8）
        assertEquals("2026/12/31(四) 11:59", MemLogic.overlayDateTime(midnight - 1, tw));
        assertEquals("2027/01/01(五) 12:00", MemLogic.overlayDateTime(midnight, tw));
        // 同一瞬間在 UTC 仍是 2026/12/31（星期四）下午 4 點
        assertEquals("2026/12/31(四) 4:00", MemLogic.overlayDateTime(midnight, 0));
        assertEquals("2026/12/25(五) 8:43", MemLogic.overlayDateTime(1_798_159_380_000L, tw)); // 2026-12-25 08:43
    }

    @Test
    public void overlayWeekdayMatchesJavaTimeEveryDay() {
        // 1900-01-01 到 2200-12-31 每天的開頭與結尾（UTC）與 java.time 比對
        long first = java.time.LocalDate.of(1900, 1, 1).toEpochDay();
        long last = java.time.LocalDate.of(2200, 12, 31).toEpochDay();
        for (long d = first; d <= last; d++) {
            int dow = java.time.LocalDate.ofEpochDay(d).getDayOfWeek().getValue() % 7; // 星期日 = 0
            char expected = MemLogic.WEEKDAYS.charAt(dow);
            assertEquals(expected, MemLogic.overlayWeekday(d * 86_400_000L, 0));
            assertEquals(expected, MemLogic.overlayWeekday(d * 86_400_000L + 86_399_999L, 0));
        }
    }

    @Test
    public void overlayDateMatchesJavaTimeEveryDay() {
        // 1900-01-01 到 2200-12-31 每天中午（UTC）與 java.time 比對
        java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("uuuu/MM/dd");
        long first = java.time.LocalDate.of(1900, 1, 1).toEpochDay();
        long last = java.time.LocalDate.of(2200, 12, 31).toEpochDay();
        for (long d = first; d <= last; d++) {
            String expected = java.time.LocalDate.ofEpochDay(d).format(f);
            assertEquals(expected, MemLogic.overlayDate(d * 86_400_000L + 43_200_000L, 0));
        }
    }

    @Test
    public void alertDotIsTwentyPercentLargerButSmallerThanCapsule() {
        assertEquals(12, MemLogic.OVERLAY_DOT_DP);
        assertEquals(29, MemLogic.alertDotPx(24)); // density 2：24 px → 29 px
        assertEquals(14, MemLogic.alertDotPx(12)); // density 1
        assertEquals(43, MemLogic.alertDotPx(36)); // density 3
        // 原膠囊至少一行 20 sp 字加上下 6 dp（> 30 dp），圓點遠小於它
        assertTrue(MemLogic.OVERLAY_DOT_DP * MemLogic.OVERLAY_ALERT_SCALE < 30);
    }

    @Test
    public void panelLines() {
        // 等待畫面：App 名稱，查不到才用完整套件名；不依字數截斷，由 TextView 依實際寬度加「…」（tv-memory-panel-detail D1）
        assertEquals("SmartTube", MemLogic.panelLabel("SmartTube", "com.liskovsoft.smarttubetv.beta"));
        assertEquals("com.hgtv.star", MemLogic.panelLabel(null, "com.hgtv.star"));
        assertEquals("com.hgtv.star", MemLogic.panelLabel("  ", "com.hgtv.star"));
        assertEquals("一二三四五六七八九十甲乙丙丁戊己", MemLogic.panelLabel("一二三四五六七八九十甲乙丙丁戊己", "x.y"));
        assertEquals("A B", MemLogic.panelLabel("A\n B", "x.y"));
        // 系統名稱太籠統的 App 用對照表（tv-memory-label-release D2）
        assertEquals("Google 助理", MemLogic.panelLabel("Google", "com.google.android.katniss"));
        assertEquals("Google 助理", MemLogic.panelLabel(null, "com.google.android.katniss"));
        assertEquals("Google", MemLogic.panelLabel("Google", "com.google.android.googlequicksearchbox"));
        assertEquals("充足", MemLogic.levelText(MemLogic.GREEN));
        assertEquals("偏低", MemLogic.levelText(MemLogic.YELLOW));
        assertEquals("不足", MemLogic.levelText(MemLogic.RED));
        assertEquals("—", MemLogic.levelText(-1));
        // 可用與交換區加比例，四捨五入到整數（tv-memory-panel-wide D2）
        assertEquals("可用 724 MB（40%）／共 1831 MB", MemLogic.panelAvailLine(724, 1831)); // 39.54%
        assertEquals("可用 687 MB（38%）／共 1831 MB", MemLogic.panelAvailLine(687, 1831)); // 37.52%
        assertEquals("可用 —", MemLogic.panelAvailLine(-1, 1831));
        assertEquals("可用 687 MB", MemLogic.panelAvailLine(687, -1)); // 總量未知不顯示比例
        assertEquals("交換區 95／199 MB（48%）", MemLogic.panelSwapLine(95, 199)); // 47.74%
        assertEquals("交換區 0／199 MB（0%）", MemLogic.panelSwapLine(0, 199));
        assertEquals("交換區 199／199 MB（100%）", MemLogic.panelSwapLine(199, 199));
        assertEquals("交換區 無", MemLogic.panelSwapLine(0, 0));
        assertEquals("144 MB", MemLogic.panelMb(144));
        assertEquals("1228 MB", MemLogic.panelMb(1228));
    }

    @Test
    public void panelPercentOfTotalMemory() {
        // 使用者回報的實機數字：總記憶體 1831 MB
        assertEquals("8%", MemLogic.panelPercent(146, 1831)); // Google Play 服務 7.97%
        assertEquals("7%", MemLogic.panelPercent(135, 1831)); // Netflix 7.37%
        assertEquals("6%", MemLogic.panelPercent(118, 1831)); // 6.44%
        assertEquals("6%", MemLogic.panelPercent(111, 1831)); // 6.06%
        assertEquals("2%", MemLogic.panelPercent(44, 1831)); // 2.40%
        assertEquals("2%", MemLogic.panelPercent(38, 1831)); // 2.08%
        // 小於 1% 顯示 <1%，不顯示 0%；剛好 1% 以上才四捨五入
        assertEquals("<1%", MemLogic.panelPercent(18, 1831)); // 0.98%
        assertEquals("<1%", MemLogic.panelPercent(0, 1831));
        assertEquals("1%", MemLogic.panelPercent(19, 1831)); // 1.04%
        assertEquals("1%", MemLogic.panelPercent(27, 1831)); // 1.47%
        assertEquals("2%", MemLogic.panelPercent(28, 1831)); // 1.53%
        assertEquals("100%", MemLogic.panelPercent(1831, 1831));
        assertEquals("100%", MemLogic.panelPercent(2000, 1831)); // 不超過 100%
        assertEquals("", MemLogic.panelPercent(146, -1)); // 總量未知
        assertEquals("", MemLogic.panelPercent(-1, 1831));
        // 用畫面上的 MB 驗算，誤差不超過 1 個百分點
        for (int mb = 0; mb <= 1831; mb++) {
            String t = MemLogic.panelPercent(mb, 1831);
            double exact = mb * 100.0 / 1831;
            if (exact < 1) {
                assertEquals("<1%", t);
            } else {
                assertTrue(t, Math.abs(Integer.parseInt(t.substring(0, t.length() - 1)) - exact) <= 0.5);
            }
        }
    }

    @Test
    public void topCountIsThreeColumnsOfFour() {
        assertEquals(12, MemLogic.TOP_COUNT);
        assertEquals(3_000, MemLogic.TOP_JSON_WAIT_MS); // AVDMEM01 等新結果最多 3 秒（tv-memory-overlay-dot D2）
    }

    // ---- 同一 App 的多個程序合併（tv-memory-panel-detail D2）----

    private static List<MemLogic.TopEntry> entries(Object... nameKb) {
        List<MemLogic.TopEntry> out = new ArrayList<>();
        for (int i = 0; i < nameKb.length; i += 2) out.add(new MemLogic.TopEntry((String) nameKb[i], (Long) nameKb[i + 1]));
        return out;
    }

    @Test
    public void mergeSumsProcessesOfSameApp() {
        List<MemLogic.TopEntry> in = entries(
                "com.liskovsoft.smarttubetv.beta", 100_000L,
                "com.mitv.tvhome", 90_000L,
                "com.liskovsoft.smarttubetv.beta:background", 50_000L,
                "com.mitv.tvhome:remote", 600L);
        List<MemLogic.TopEntry> out = MemLogic.mergeByPackage(in, null, MemLogic.TOP_COUNT);
        assertEquals(2, out.size());
        assertEquals("com.liskovsoft.smarttubetv.beta", out.get(0).name);
        assertEquals(150_000L, out.get(0).kb);
        assertEquals(146, out.get(0).mb); // 150000 kB ÷ 1024 = 146.48
        assertEquals("com.mitv.tvhome", out.get(1).name);
        assertEquals(90_600L, out.get(1).kb);
        assertEquals(88, out.get(1).mb);
    }

    @Test
    public void mergeKeepsKbPrecision() {
        // 三個程序各 1000 kB（各自只有 0 MB），合併後 2 MB，而不是 0＋0＋0
        List<MemLogic.TopEntry> out = MemLogic.mergeByPackage(
                entries("com.a.b", 1000L, "com.a.b:x", 1000L, "com.a.b:y", 1000L), null, 8);
        assertEquals(1, out.size());
        assertEquals(2, out.get(0).mb);
    }

    @Test
    public void mergeUsesResolverAndLimitsToMax() {
        Map<String, String> owners = new HashMap<>();
        owners.put("com.google.android.gms.persistent", "com.google.android.gms");
        owners.put("com.google.process.gapps", "com.google.android.gms");
        MemLogic.PackageResolver r = owners::get; // 查不到回傳 null → 用冒號前名稱
        List<MemLogic.TopEntry> in = entries(
                "com.google.android.gms.persistent", 40_000L,
                "com.google.process.gapps", 30_000L,
                "com.p1", 60_000L, "com.p2", 50_000L, "com.p3", 45_000L, "com.p4", 35_000L,
                "com.p5", 25_000L, "com.p6", 20_000L, "com.p7", 15_000L, "com.p8", 10_000L,
                "com.p1:sub", 1_000L);
        List<MemLogic.TopEntry> out = MemLogic.mergeByPackage(in, r, 8);
        assertEquals(8, out.size());
        assertEquals("com.google.android.gms", out.get(0).name);
        assertEquals(70_000L, out.get(0).kb);
        assertEquals("com.p1", out.get(1).name);
        assertEquals(61_000L, out.get(1).kb);
        assertEquals("com.p7", out.get(7).name); // 合併後 9 個 App，第 9 名 com.p8 被截掉
        for (int i = 1; i < out.size(); i++) assertTrue(out.get(i - 1).kb >= out.get(i).kb);
        // 套件名不重複
        java.util.Set<String> names = new java.util.HashSet<>();
        for (MemLogic.TopEntry e : out) assertTrue(names.add(e.name));
        assertTrue(MemLogic.mergeByPackage(new ArrayList<>(), r, 8).isEmpty());
    }

    @Test
    public void mergeTiesKeepFirstSeenOrder() {
        List<MemLogic.TopEntry> out = MemLogic.mergeByPackage(
                entries("com.b", 2048L, "com.a", 2048L, "com.c", 4096L), null, 8);
        assertEquals("com.c", out.get(0).name);
        assertEquals("com.b", out.get(1).name);
        assertEquals("com.a", out.get(2).name);
    }

    @Test
    public void parentNameStripsLastSegment() {
        assertEquals("com.google.android.gms", MemLogic.parentName("com.google.android.gms.persistent"));
        assertEquals("com.google", MemLogic.parentName("com.google.android"));
        assertNull(MemLogic.parentName("com.google"));
        assertNull(MemLogic.parentName("system"));
        assertNull(MemLogic.parentName(null));
    }

    // ---- JSON ----

    @Test
    public void jsonMatchesProtocol() {
        MemHistory h = new MemHistory(10);
        long base = 1_734_564_300_000L; // 剛好在分鐘開始
        h.record(base, 430, MemLogic.YELLOW);
        h.record(base + 60_000, 425, MemLogic.YELLOW);
        MemLogic.Status s = new MemLogic.Status();
        s.availMb = 425;
        s.totalMb = 1831;
        s.swapTotalMb = 511;
        s.swapUsedMb = 120;
        s.level = MemLogic.YELLOW;
        s.lowMemory = false;
        s.thresholdMb = 216;
        s.topNames = new String[]{"com.hgtv.star", "com.netflix.ninja"};
        s.topMb = new int[]{118, 115};
        s.topAgeSec = 12;
        s.topStatus = "ok";
        s.topSource = "oom";
        s.pollSec = 5;
        s.overlay = true;
        s.dump = true;
        s.tsSec = (base + 90_000) / 1000;
        String json = MemLogic.toJson(s, h, base + 90_000);
        assertEquals("{\"avail\":425,\"total\":1831,\"swapTotal\":511,\"swapUsed\":120,\"state\":\"yellow\","
                + "\"lowMemory\":false,\"threshold\":216,"
                + "\"top\":[[\"com.hgtv.star\",118],[\"com.netflix.ninja\",115]],\"topAge\":12,\"topStatus\":\"ok\","
                + "\"topSource\":\"oom\","
                + "\"poll\":5,\"overlay\":true,\"dump\":true,\"ts\":1734564390,"
                + "\"history\":[[1734564300,430],[1734564360,425]],"
                + "\"autoClean\":{\"enabled\":true,\"lastRunTs\":-1,\"lastKilled\":[],\"lastGainMB\":0}}", json);
        assertFalse(json.contains("\n"));
    }

    @Test
    public void jsonWithoutDataStillValidShape() {
        String json = MemLogic.toJson(new MemLogic.Status(), new MemHistory(5), 0);
        assertEquals("{\"avail\":-1,\"total\":-1,\"swapTotal\":0,\"swapUsed\":0,\"state\":\"unknown\","
                + "\"lowMemory\":false,\"threshold\":-1,\"top\":[],\"topAge\":-1,\"topStatus\":\"notRun\",\"topSource\":null,"
                + "\"poll\":0,\"overlay\":false,\"dump\":false,\"ts\":0,\"history\":[],"
                + "\"autoClean\":{\"enabled\":true,\"lastRunTs\":-1,\"lastKilled\":[],\"lastGainMB\":0}}", json);
    }

    @Test
    public void jsonIncludesLastAutoClean() {
        MemLogic.Status s = new MemLogic.Status();
        s.autoCleanEnabled = false;
        s.autoCleanLastRunTs = 1_797_923_250L;
        s.autoCleanLastKilled = new String[]{"com.example.a", "com.example.b"};
        s.autoCleanLastGainMb = 312;
        String json = MemLogic.toJson(s, new MemHistory(5), 0);
        assertTrue(json.endsWith(",\"history\":[],\"autoClean\":{\"enabled\":false,\"lastRunTs\":1797923250,"
                + "\"lastKilled\":[\"com.example.a\",\"com.example.b\"],\"lastGainMB\":312}}"));
    }

    @Test
    public void jsonEscapesStrings() {
        StringBuilder sb = new StringBuilder();
        MemLogic.appendString(sb, "a\"b\\c\nd\u0001");
        assertEquals("\"a\\\"b\\\\c\\nd\\u0001\"", sb.toString());
    }

    @Test
    public void fullDayReplyFitsPhoneHelloLimit() {
        MemHistory h = new MemHistory(MemLogic.HISTORY_CAPACITY);
        long base = 1_734_564_300_000L;
        for (int i = 0; i < MemLogic.HISTORY_CAPACITY; i++) h.record(base + i * 60_000L, 30000, MemLogic.RED);
        MemLogic.Status s = new MemLogic.Status();
        // 回傳最多 TOP_COUNT（12）筆（tv-memory-panel-wide D3），以長套件名估最大長度
        s.topNames = new String[MemLogic.TOP_COUNT];
        s.topMb = new int[MemLogic.TOP_COUNT];
        for (int i = 0; i < MemLogic.TOP_COUNT; i++) {
            s.topNames[i] = "com.example.very.long.package.name.number" + i + ".with.extra.segments.for.width";
            s.topMb[i] = 1234 - i;
        }
        // 自動清理最多 3 個套件（tv-auto-clean D4）
        s.autoCleanLastRunTs = base / 1000;
        s.autoCleanLastKilled = new String[CleanLogic.MAX_KILL_PER_RUN];
        for (int i = 0; i < CleanLogic.MAX_KILL_PER_RUN; i++) {
            s.autoCleanLastKilled[i] = "com.example.very.long.package.name.killed" + i + ".with.extra.segments.for.width";
        }
        s.autoCleanLastGainMb = -1234;
        String json = MemLogic.toJson(s, h, base + (MemLogic.HISTORY_CAPACITY - 1) * 60_000L);
        assertTrue(json.length() < CamStream.MAX_HELLO);
    }
}
