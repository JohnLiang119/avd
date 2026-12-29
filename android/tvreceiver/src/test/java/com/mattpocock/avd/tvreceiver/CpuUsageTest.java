package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;

import org.junit.Test;

public class CpuUsageTest {

    private static CpuUsage.Dump dump(String text) throws IOException {
        return CpuUsage.parseDumpsysCpuinfo(new BufferedReader(new StringReader(text)));
    }

    @Test
    public void textAndValidity() {
        assertEquals("23%", CpuUsage.text(23));
        assertEquals("0%", CpuUsage.text(0)); // 真的量到 0% 可以顯示
        assertEquals("100%", CpuUsage.text(100));
        assertEquals("", CpuUsage.text(CpuUsage.NONE)); // 讀不到：不顯示，不是 0%
        assertEquals("", CpuUsage.text(101));
        assertTrue(CpuUsage.valid(0));
        assertFalse(CpuUsage.valid(CpuUsage.NONE));
    }

    @Test
    public void colorBoundaries() {
        assertEquals(NetSpeed.RSSI_COLOR_GOOD, CpuUsage.color(0));
        assertEquals(NetSpeed.RSSI_COLOR_GOOD, CpuUsage.color(60));
        assertEquals(NetSpeed.RSSI_COLOR_FAIR, CpuUsage.color(61));
        assertEquals(NetSpeed.RSSI_COLOR_FAIR, CpuUsage.color(85));
        assertEquals(NetSpeed.RSSI_COLOR_WEAK, CpuUsage.color(86));
        assertEquals(NetSpeed.RSSI_COLOR_WEAK, CpuUsage.color(100));
    }

    @Test
    public void percentRoundsAndRejectsBadDeltas() {
        assertEquals(23, CpuUsage.percent(230, 1000));
        assertEquals(0, CpuUsage.percent(0, 1000));
        assertEquals(100, CpuUsage.percent(1000, 1000));
        assertEquals(100, CpuUsage.percent(1200, 1000)); // 不超過 100
        assertEquals(1, CpuUsage.percent(5, 1000)); // 0.5% 四捨五入
        assertEquals(0, CpuUsage.percent(4, 1000));
        assertEquals(CpuUsage.NONE, CpuUsage.percent(10, 0)); // 兩次取樣之間沒有時間經過
        assertEquals(CpuUsage.NONE, CpuUsage.percent(-1, 1000));
    }

    @Test
    public void procStatFirstLine() {
        long[] a = new long[2];
        long[] b = new long[2];
        // user nice system idle iowait irq softirq steal guest guest_nice
        assertTrue(CpuUsage.parseProcStat("cpu  1000 50 500 8000 200 30 20 0 0 0", a));
        assertEquals(9800, a[CpuUsage.STAT_TOTAL]);
        assertEquals(1600, a[CpuUsage.STAT_BUSY]); // 扣掉 idle 與 iowait
        assertTrue(CpuUsage.parseProcStat("cpu  1200 50 530 8700 220 30 20 0 0 0", b));
        // 總計 +950、忙碌 +230 → 24%
        assertEquals(24, CpuUsage.percent(b[CpuUsage.STAT_BUSY] - a[CpuUsage.STAT_BUSY],
                b[CpuUsage.STAT_TOTAL] - a[CpuUsage.STAT_TOTAL]));
        // guest 已含在 user，不重複計
        assertTrue(CpuUsage.parseProcStat("cpu  100 0 0 100 0 0 0 0 999 999", a));
        assertEquals(200, a[CpuUsage.STAT_TOTAL]);
        // 舊核心只有四欄
        assertTrue(CpuUsage.parseProcStat("cpu 10 0 5 85", a));
        assertEquals(100, a[CpuUsage.STAT_TOTAL]);
        assertEquals(15, a[CpuUsage.STAT_BUSY]);
    }

    @Test
    public void procStatRejectsOtherLines() {
        long[] out = new long[2];
        assertFalse(CpuUsage.parseProcStat(null, out));
        assertFalse(CpuUsage.parseProcStat("", out));
        assertFalse(CpuUsage.parseProcStat("cpu0 1000 50 500 8000 200 30 20 0", out)); // 單一核心那行
        assertFalse(CpuUsage.parseProcStat("intr 12345 0 0", out));
        assertFalse(CpuUsage.parseProcStat("cpu  1 2 x 4", out));
        assertFalse(CpuUsage.parseProcStat("cpu  1 2", out));
    }

    @Test
    public void dumpsysTotalLine() throws IOException {
        CpuUsage.Dump d = dump("Load: 1.2 / 0.9 / 0.7\n"
                + "CPU usage from 250183ms to 12453ms ago (2026-12-29 08:39:00.123 to 2026-12-29 08:42:57.853):\n"
                + "  12% 1234/system_server: 8% user + 4% kernel / faults: 1200 minor\n"
                + "  130% 2345/com.example.video: 110% user + 20% kernel\n" // 單一程序可以超過 100%
                + "  0.5% 77/kworker/0:1: 0% user + 0.5% kernel\n"
                + "23% TOTAL: 12% user + 9% kernel + 0.5% iowait + 0.3% irq + 0.2% softirq\n");
        assertNull(d.error);
        assertEquals(23, d.percent);
        assertEquals(250183, d.fromAgoMs);
        assertEquals(12453, d.toAgoMs);
    }

    @Test
    public void dumpsysDecimalTotalIsRounded() throws IOException {
        assertEquals(3, dump("CPU usage from 9000ms to 4000ms ago:\n3.4% TOTAL: 1.9% user + 1.3% kernel\n").percent);
        assertEquals(1, dump("0.5% TOTAL: 0.3% user + 0.2% kernel\n").percent);
        assertEquals(0, dump("0% TOTAL: 0% user + 0% kernel\n").percent);
        assertEquals(100, dump("100% TOTAL: 90% user + 10% kernel\n").percent);
    }

    @Test
    public void dumpsysWindowIsOptional() throws IOException {
        // 系統時間往回跳時印「ms later」，區間不採用，但 TOTAL 仍可用
        CpuUsage.Dump d = dump("CPU usage from 120ms to 5120ms later:\n45% TOTAL: 30% user + 15% kernel\n");
        assertNull(d.error);
        assertEquals(45, d.percent);
        assertEquals(-1, d.fromAgoMs);
        assertEquals(-1, d.toAgoMs);
        // 「with 98% awake」的變體
        d = dump("CPU usage from 60000ms to 0ms ago with 98% awake:\n7% TOTAL: 4% user + 3% kernel\n");
        assertEquals(7, d.percent);
        assertEquals(60000, d.fromAgoMs);
        assertEquals(0, d.toAgoMs);
    }

    @Test
    public void dumpsysBlockedOrUnreadable() throws IOException {
        CpuUsage.Dump d = dump("Can't find service: cpuinfo\n");
        assertNotNull(d.error);
        assertTrue(d.error.contains("找不到 cpuinfo 服務"));
        assertEquals(CpuUsage.NONE, d.percent);

        d = dump("Permission Denial: can't dump cpuinfo from from pid=4321, uid=10085 due to missing "
                + "android.permission.PACKAGE_USAGE_STATS permission\n");
        assertNotNull(d.error);
        assertTrue(d.error.contains("權限不足"));

        d = dump("Load: 0.1 / 0.2 / 0.3\nCPU usage from 9000ms to 4000ms ago:\n");
        assertNotNull(d.error);
        assertTrue(d.error.contains("沒有 TOTAL"));
        assertEquals(CpuUsage.NONE, d.percent);

        assertNotNull(dump("").error);
    }

    @Test
    public void idlePercentAveragesCountedCores() {
        long window = 10_000_000; // 10 秒
        long[] base = {1_000_000, 2_000_000, 3_000_000, 4_000_000};
        // 四個核心各閒置 9、8、7、6 秒 → 忙碌 10%、20%、30%、40% → 平均 25%
        long[] cur = {10_000_000, 10_000_000, 10_000_000, 10_000_000};
        boolean[] all = {true, true, true, true};
        assertEquals(25, CpuUsage.idlePercent(base, cur, all, window));
        // 只計入確認過的核心（前兩個）→ 15%
        assertEquals(15, CpuUsage.idlePercent(base, cur, new boolean[] {true, true, false, false}, window));
    }

    @Test
    public void idlePercentEdgeCases() {
        long window = 5_000_000;
        boolean[] both = {true, true};
        // 整個區間都沒有進入閒置的核心視為全忙；另一個全閒 → 50%
        assertEquals(50, CpuUsage.idlePercent(new long[] {100, 100}, new long[] {100, 5_000_100}, both, window));
        // 上一段閒置晚入帳，增量超過區間：以區間計（0% 忙碌），不會變成負的
        assertEquals(0, CpuUsage.idlePercent(new long[] {0, 0}, new long[] {9_000_000, 5_000_000}, both, window));
        // 計數被重設（變小）的核心不計，只剩另一個：閒置 4 秒 → 20%
        assertEquals(20, CpuUsage.idlePercent(new long[] {8_000_000, 0}, new long[] {1_000, 4_000_000}, both, window));
        // 沒有可計的核心、或區間不是正數：讀不到
        assertEquals(CpuUsage.NONE, CpuUsage.idlePercent(new long[] {0, 0}, new long[] {1, 1},
                new boolean[] {false, false}, window));
        assertEquals(CpuUsage.NONE, CpuUsage.idlePercent(new long[] {0, 0}, new long[] {1, 1}, both, 0));
    }

    private static final long SEC = 1_000_000;

    @Test
    public void idleWindowNeedsTwoSamplesThenUsesUpToTenSeconds() {
        CpuUsage.IdleWindow w = new CpuUsage.IdleWindow(2);
        boolean[] ok = {true, true};
        // 第一次取樣：沒有東西可以相減
        assertEquals(CpuUsage.NONE, w.add(0, new long[] {0, 0}, new long[] {0, 0}, ok));
        // 5 秒後：兩核心各閒置 4 秒 → 20%（5 秒區間）
        assertEquals(20, w.add(5 * SEC, new long[] {4 * SEC, 4 * SEC}, new long[] {10, 10}, ok));
        // 再 5 秒：這 5 秒各閒置 2 秒；以 10 秒區間計 → 閒置 6/10 → 40%
        assertEquals(40, w.add(10 * SEC, new long[] {6 * SEC, 6 * SEC}, new long[] {20, 20}, ok));
        // 再 5 秒全閒置：最近 10 秒（5～15 秒）閒置 7/10 → 30%
        assertEquals(30, w.add(15 * SEC, new long[] {11 * SEC, 11 * SEC}, new long[] {30, 30}, ok));
        assertEquals(3, w.count());
    }

    @Test
    public void idleWindowOnlyCountsCoresSeenMoving() {
        CpuUsage.IdleWindow w = new CpuUsage.IdleWindow(2);
        boolean[] ok = {true, true};
        w.add(0, new long[] {0, 500}, new long[] {0, 7}, ok);
        // 核心 1 的計數完全沒動：無法分辨全忙或全睡，不計入；核心 0 閒置 4.5 秒 → 10%
        assertEquals(10, w.add(5 * SEC, new long[] {4_500_000, 500}, new long[] {9, 7}, ok));
        // 核心 1 開始有計數：確認後計入。10 秒區間：核心 0 閒置 9 秒（10%）、核心 1 閒置 5 秒（50%）→ 30%
        assertEquals(30, w.add(10 * SEC, new long[] {9 * SEC, 500 + 5 * SEC}, new long[] {18, 8}, ok));
        // 確認過的核心 1 接下來整段都沒進閒置：視為全忙。
        // 最近 10 秒：核心 0 閒置 9.5 秒（5%），核心 1 閒置 5 秒（50%）→ 28%（27.5 四捨五入）
        assertEquals(28, w.add(15 * SEC, new long[] {14 * SEC, 500 + 5 * SEC}, new long[] {27, 8}, ok));
        // 再一次：核心 1 最近 10 秒完全沒有閒置 → 100%；核心 0 閒置 10 秒 → 0% → 平均 50%
        assertEquals(50, w.add(20 * SEC, new long[] {19 * SEC, 500 + 5 * SEC}, new long[] {36, 8}, ok));
    }

    @Test
    public void idleWindowNoMovingCoreMeansUnreadable() {
        CpuUsage.IdleWindow w = new CpuUsage.IdleWindow(2);
        boolean[] ok = {true, true};
        w.add(0, new long[] {100, 200}, new long[] {1, 2}, ok);
        // 統計沒有在運作：不顯示，而不是顯示 100%
        assertEquals(CpuUsage.NONE, w.add(5 * SEC, new long[] {100, 200}, new long[] {1, 2}, ok));
        assertEquals(CpuUsage.NONE, w.add(10 * SEC, new long[] {100, 200}, new long[] {1, 2}, ok));
    }

    @Test
    public void idleWindowSkipsUnreadableCoresAndKeepsValidationAfterClear() {
        CpuUsage.IdleWindow w = new CpuUsage.IdleWindow(2);
        boolean[] ok = {true, true};
        w.add(0, new long[] {0, 0}, new long[] {0, 0}, ok);
        assertEquals(50, w.add(5 * SEC, new long[] {4 * SEC, 1 * SEC}, new long[] {5, 5}, ok));
        // 核心 1 離線（檔案讀不到）：只剩核心 0，最近 10 秒閒置 8 秒 → 20%
        assertEquals(20, w.add(10 * SEC, new long[] {8 * SEC, 0}, new long[] {9, 0}, new boolean[] {true, false}));
        // 取樣中斷後重新開始：先沒有值，下一次只看重新開始之後的區間，已確認的核心不必重新確認
        w.clear();
        assertEquals(0, w.count());
        assertEquals(CpuUsage.NONE, w.add(100 * SEC, new long[] {90 * SEC, 50 * SEC}, new long[] {99, 99}, ok));
        // 核心 0 這 5 秒完全沒進閒置（全忙）、核心 1 全閒置 → 50%
        assertEquals(50, w.add(105 * SEC, new long[] {90 * SEC, 55 * SEC}, new long[] {99, 120}, ok));
    }
}
