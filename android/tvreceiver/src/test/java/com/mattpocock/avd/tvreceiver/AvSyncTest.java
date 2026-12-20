package com.mattpocock.avd.tvreceiver;

import static org.junit.Assert.*;

import org.junit.Test;

public class AvSyncTest {

    @Test
    public void decide() {
        long clock = 10_000_000;
        assertEquals(AvSync.SHOW, AvSync.decide(clock, clock));
        assertEquals(AvSync.SHOW, AvSync.decide(clock + 40_000, clock));
        assertEquals(AvSync.WAIT, AvSync.decide(clock + 40_001, clock));
        assertEquals(AvSync.SHOW, AvSync.decide(clock - 100_000, clock));
        assertEquals(AvSync.DROP, AvSync.decide(clock - 100_001, clock));
        // 沒有聲音時鐘、或時間基準差太多：收到就顯示
        assertEquals(AvSync.SHOW, AvSync.decide(clock, -1));
        assertEquals(AvSync.SHOW, AvSync.decide(clock + 1_000_000, clock));
        assertEquals(AvSync.SHOW, AvSync.decide(clock - 5_000_000, clock));
    }

    @Test
    public void ptsAtFindsSegment() {
        long[] frames = new long[4];
        long[] pts = new long[4];
        // 三筆：第 0、1024、2048 格，PTS 1 秒起，中間第 2048 格因丟包跳了 100 ms
        frames[0] = 0;
        pts[0] = 1_000_000;
        frames[1] = 1024;
        pts[1] = 1_021_333;
        frames[2] = 2048;
        pts[2] = 1_142_666;
        assertEquals(1_000_000, AvSync.ptsAt(frames, pts, 0, 3, 0, 48000));
        assertEquals(1_000_000 + 10_000, AvSync.ptsAt(frames, pts, 0, 3, 480, 48000));
        assertEquals(1_142_666 + 10_000, AvSync.ptsAt(frames, pts, 0, 3, 2048 + 480, 48000));
        assertEquals(-1, AvSync.ptsAt(frames, pts, 0, 0, 10, 48000));
    }

    @Test
    public void ptsAtWrapsAround() {
        long[] frames = {4096, 1024, 2048, 3072};
        long[] pts = {400, 100, 200, 300};
        // 最舊的在索引 1，共 4 筆
        assertEquals(300, AvSync.ptsAt(frames, pts, 1, 4, 3072, 48000));
        assertEquals(400 + 1000, AvSync.ptsAt(frames, pts, 1, 4, 4096 + 48, 48000));
        assertEquals(-1, AvSync.ptsAt(frames, pts, 1, 4, 1000, 48000)); // 比最舊一筆還早
    }

    @Test
    public void statsLines() {
        AvSync.Stats s = new AvSync.Stats();
        assertArrayEquals(new String[]{null, null}, s.take(0, 0));
        s.onShown(10_000);
        s.onShown(-5_000);
        s.onShown(30_000);
        s.onLate(-150_000);
        s.onLate(-120_000);
        String[] lines = s.take(3, 95);
        assertEquals("同步 影像-聲音=+12 ms（-5～+30） 影像佇列=3 聲音緩衝=95 ms", lines[0]);
        assertEquals("丟格 過期 2 格（最多 150 ms）", lines[1]);
        assertArrayEquals(new String[]{null, null}, s.take(0, 0)); // 取完歸零
        assertEquals("0", AvSync.signedMs(400));
    }
}
