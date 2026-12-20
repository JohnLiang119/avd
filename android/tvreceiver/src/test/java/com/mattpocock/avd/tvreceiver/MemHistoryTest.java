package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.*;

import org.junit.Test;

public class MemHistoryTest {

    private static final long BASE = 1_734_564_300_000L; // 剛好在分鐘開始

    private static String recent(MemHistory h, long now, int minutes) {
        StringBuilder sb = new StringBuilder();
        h.appendRecentJson(sb, now, minutes);
        return sb.toString();
    }

    @Test
    public void mergesSamplesWithinSameMinuteKeepingWorst() {
        MemHistory h = new MemHistory(10);
        h.record(BASE, 450, MemLogic.YELLOW);
        h.record(BASE + 5_000, 420, MemLogic.YELLOW);
        h.record(BASE + 10_000, 520, MemLogic.GREEN);
        h.record(BASE + 15_000, 280, MemLogic.RED);
        h.record(BASE + 59_999, 600, MemLogic.GREEN);
        assertEquals(1, h.size());
        assertArrayEquals(new long[]{BASE / 1000, 280, MemLogic.RED}, h.get(0));
        h.record(BASE + 60_000, 600, MemLogic.GREEN);
        assertEquals(2, h.size());
        assertArrayEquals(new long[]{BASE / 1000 + 60, 600, MemLogic.GREEN}, h.get(0));
        assertArrayEquals(new long[]{BASE / 1000, 280, MemLogic.RED}, h.get(1));
        assertNull(h.get(2));
    }

    @Test
    public void wrapsAroundAtCapacity() {
        MemHistory h = new MemHistory(3);
        for (int i = 0; i < 5; i++) h.record(BASE + i * 60_000L, 100 + i, MemLogic.RED);
        assertEquals(3, h.size());
        assertEquals(104, h.get(0)[1]);
        assertEquals(103, h.get(1)[1]);
        assertEquals(102, h.get(2)[1]);
        assertEquals("[[" + (BASE / 1000 + 120) + ",102],[" + (BASE / 1000 + 180) + ",103],["
                + (BASE / 1000 + 240) + ",104]]", recent(h, BASE + 240_000, 60));
    }

    @Test
    public void replyOnlyCoversRecentMinutesOldestFirst() {
        MemHistory h = new MemHistory(MemLogic.HISTORY_CAPACITY);
        for (int i = 0; i < 90; i++) h.record(BASE + i * 60_000L, 400 + i, MemLogic.YELLOW);
        long now = BASE + 89 * 60_000L + 30_000; // 第 89 分鐘的中間
        String json = recent(h, now, 60);
        assertTrue(json.startsWith("[[" + (BASE / 1000 + 30 * 60) + ",430],"));
        assertTrue(json.endsWith(",[" + (BASE / 1000 + 89 * 60) + ",489]]"));
        assertEquals(60, json.split("\\],\\[").length);
    }

    @Test
    public void gapsAreNotPadded() {
        MemHistory h = new MemHistory(100);
        h.record(BASE, 500, MemLogic.GREEN);
        h.record(BASE + 50 * 60_000L, 300, MemLogic.YELLOW); // 中間程序沒取樣
        assertEquals("[[" + (BASE / 1000) + ",500],[" + (BASE / 1000 + 3000) + ",300]]",
                recent(h, BASE + 50 * 60_000L, 60));
        assertEquals("[[" + (BASE / 1000 + 3000) + ",300]]", recent(h, BASE + 61 * 60_000L, 60));
        assertEquals("[]", recent(h, BASE + 200 * 60_000L, 60));
    }

    @Test
    public void emptyHistory() {
        assertEquals("[]", recent(new MemHistory(10), BASE, 60));
        assertEquals(0, new MemHistory(10).size());
    }

    @Test
    public void clampsAvailToShortRange() {
        MemHistory h = new MemHistory(2);
        h.record(BASE, -5, MemLogic.RED);
        assertEquals(0, h.get(0)[1]);
        h.record(BASE + 60_000, 100_000, MemLogic.GREEN);
        assertEquals(Short.MAX_VALUE, h.get(0)[1]);
    }

    @Test
    public void copyRecentOldestFirstWithinWindow() {
        MemHistory h = new MemHistory(100);
        for (int m = 0; m < 70; m++) h.record(BASE + m * 60_000L, 600 - m, m < 65 ? MemLogic.GREEN : MemLogic.YELLOW);
        long now = BASE + 69 * 60_000L + 5_000;
        long[] minutes = new long[60];
        int[] avail = new int[60];
        byte[] levels = new byte[60];
        int n = h.copyRecent(now, 60, minutes, avail, levels);
        assertEquals(60, n);
        assertEquals(BASE / 60_000 + 10, minutes[0]); // 最舊的是第 10 分鐘
        assertEquals(590, avail[0]);
        assertEquals(BASE / 60_000 + 69, minutes[59]); // 最新的在最後
        assertEquals(531, avail[59]);
        assertEquals(MemLogic.YELLOW, levels[59]);
        assertEquals(MemLogic.GREEN, levels[54]);
        // 不足 60 筆：只複製現有的
        MemHistory few = new MemHistory(10);
        few.record(BASE, 700, MemLogic.GREEN);
        few.record(BASE + 60_000L, 650, MemLogic.GREEN);
        assertEquals(2, few.copyRecent(BASE + 60_000L, 60, minutes, avail, levels));
        assertEquals(700, avail[0]);
        assertEquals(650, avail[1]);
        assertEquals(0, new MemHistory(10).copyRecent(BASE, 60, minutes, avail, levels));
    }
}
