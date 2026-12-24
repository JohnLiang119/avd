package com.mattpocock.avd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class WatchNotifyLogicTest {

    /** 台灣時區 +8。 */
    private static final long TW = 8 * 3_600_000L;
    /** 2026/12/24 14:05:00（+8）＝ 06:05:00 UTC。 */
    private static final long T1405 = 1_798_092_300L;

    private static String tv(String state, int avail, long ts, long cleanTs, int killed, int gain, String history) {
        StringBuilder k = new StringBuilder();
        for (int i = 0; i < killed; i++) k.append(i > 0 ? "," : "").append("\"pkg").append(i).append('"');
        return "{\"avail\":" + avail + ",\"total\":2000,\"state\":\"" + state + "\",\"ts\":" + ts
                + ",\"history\":" + history
                + ",\"autoClean\":{\"enabled\":true,\"lastRunTs\":" + cleanTs + ",\"lastKilled\":[" + k
                + "],\"lastGainMB\":" + gain + "}}";
    }

    @Test
    public void hhmmUsesPhoneOffset() {
        assertEquals("14:05", WatchNotifyLogic.hhmm(T1405, TW));
        assertEquals("06:05", WatchNotifyLogic.hhmm(T1405, 0));
        assertEquals("00:00", WatchNotifyLogic.hhmm(0, 0));
        assertEquals("23:59", WatchNotifyLogic.hhmm(-60, 0));
    }

    @Test
    public void firstPollRemembersCleanWithoutNotifying() throws Exception {
        WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(
                tv("green", 900, T1405 + 600, T1405, 3, 180, "[]"), WatchNotifyLogic.UNKNOWN, TW);
        assertNull(r.title);
        assertEquals(T1405, r.state.cleanTs);
        assertFalse(r.state.redNotified);
        assertEquals(T1405 + 600, r.state.pollTs);
        assertEquals("14:15 電視綠燈，剩 900 MB", r.summary);
    }

    @Test
    public void newCleanIsReported() throws Exception {
        WatchNotifyLogic.TvState prev = new WatchNotifyLogic.TvState(100, false, T1405 - 900);
        WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(
                tv("green", 620, T1405 + 300, T1405, 3, 180, "[]"), prev, TW);
        assertEquals("電視已自動清理", r.title);
        assertEquals("14:05 清掉 3 個 App，多出 180 MB；現在剩 620 MB（綠燈）", r.text);
        assertEquals(T1405, r.state.cleanTs);
    }

    @Test
    public void cleanWithNothingToKillWhileStillRed() throws Exception {
        WatchNotifyLogic.TvState prev = new WatchNotifyLogic.TvState(100, false, T1405 - 900);
        WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(
                tv("red", 250, T1405 + 60, T1405, 0, 0, "[]"), prev, TW);
        assertEquals("電視記憶體紅燈", r.title);
        assertEquals("14:05 沒有可清的 App；現在剩 250 MB（紅燈）", r.text);
        assertTrue(r.state.redNotified);
    }

    @Test
    public void redIsReportedOncePerEpisode() throws Exception {
        WatchNotifyLogic.TvState prev = new WatchNotifyLogic.TvState(T1405, false, T1405);
        WatchNotifyLogic.TvResult r1 = WatchNotifyLogic.evaluateTv(
                tv("red", 250, T1405 + 900, T1405, 2, 50, "[]"), prev, TW);
        assertEquals("電視記憶體紅燈", r1.title);
        assertEquals("現在剩 250 MB", r1.text);
        assertTrue(r1.state.redNotified);

        WatchNotifyLogic.TvResult r2 = WatchNotifyLogic.evaluateTv(
                tv("red", 240, T1405 + 1800, T1405, 2, 50, "[]"), r1.state, TW);
        assertNull(r2.title);
        assertTrue(r2.state.redNotified);

        // 恢復綠燈後重新武裝，下一段紅燈會再通知
        WatchNotifyLogic.TvResult r3 = WatchNotifyLogic.evaluateTv(
                tv("green", 800, T1405 + 2700, T1405, 2, 50, "[]"), r2.state, TW);
        assertNull(r3.title);
        assertFalse(r3.state.redNotified);
        WatchNotifyLogic.TvResult r4 = WatchNotifyLogic.evaluateTv(
                tv("red", 280, T1405 + 3600, T1405, 2, 50, "[]"), r3.state, TW);
        assertEquals("電視記憶體紅燈", r4.title);
    }

    @Test
    public void redBetweenPollsFromHistory() throws Exception {
        long poll = T1405 - 600;
        String history = "[[" + (poll - 60) + ",100],[" + (T1405 - 60) + ",320],[" + T1405 + ",260],["
                + (T1405 + 60) + ",410]]";
        WatchNotifyLogic.TvState prev = new WatchNotifyLogic.TvState(T1405 - 7200, false, poll);
        WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(
                tv("green", 700, T1405 + 300, T1405 - 7200, 0, 0, history), prev, TW);
        assertEquals("電視記憶體曾亮紅燈", r.title);
        assertEquals("14:05 最低剩 260 MB；現在剩 700 MB（綠燈）", r.text);
    }

    @Test
    public void historyBeforeLastPollOrAlreadyNotifiedIsIgnored() throws Exception {
        long poll = T1405;
        String history = "[[" + (poll - 60) + ",100],[" + (poll + 60) + ",350]]";
        WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(
                tv("yellow", 450, poll + 300, 0, 0, 0, history), new WatchNotifyLogic.TvState(0, false, poll), TW);
        assertNull(r.title);
        assertEquals("14:10 電視黃燈，剩 450 MB", r.summary);

        // 上次就是紅燈中（已通知）：這段紅燈的尾巴不再補發
        String red = "[[" + (poll + 60) + ",200]]";
        WatchNotifyLogic.TvResult r2 = WatchNotifyLogic.evaluateTv(
                tv("green", 700, poll + 300, 0, 0, 0, red), new WatchNotifyLogic.TvState(0, true, poll), TW);
        assertNull(r2.title);
        assertFalse(r2.state.redNotified);
    }

    @Test
    public void tvRestartResetsCleanTsAndNextCleanIsReported() throws Exception {
        WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(
                tv("green", 900, T1405, 0, 0, 0, "[]"), new WatchNotifyLogic.TvState(T1405 - 3600, false, T1405 - 900), TW);
        assertNull(r.title);
        assertEquals(0, r.state.cleanTs);
        WatchNotifyLogic.TvResult r2 = WatchNotifyLogic.evaluateTv(
                tv("green", 900, T1405 + 900, T1405 + 600, 1, 90, "[]"), r.state, TW);
        assertEquals("電視已自動清理", r2.title);
        assertEquals("14:15 清掉 1 個 App，多出 90 MB；現在剩 900 MB（綠燈）", r2.text);
    }

    @Test
    public void oldTvWithoutAutoCleanStillReportsRed() throws Exception {
        String json = "{\"avail\":200,\"state\":\"red\",\"ts\":" + T1405 + "}";
        WatchNotifyLogic.TvResult r = WatchNotifyLogic.evaluateTv(json, WatchNotifyLogic.UNKNOWN, TW);
        assertEquals("電視記憶體紅燈", r.title);
        assertEquals(-1, r.state.cleanTs);
        assertEquals("14:05 電視紅燈，剩 200 MB", r.summary);
    }

    @Test(expected = org.json.JSONException.class)
    public void malformedReplyThrows() throws Exception {
        WatchNotifyLogic.evaluateTv("Permission Denial", WatchNotifyLogic.UNKNOWN, TW);
    }

    @Test
    public void textsAndClip() {
        assertEquals("14:05 連不上電視（192.168.1.5）",
                WatchNotifyLogic.unreachableSummary(T1405 * 1000 + 30_000, TW, "192.168.1.5"));
        assertEquals("ICRT 播放中，預計 07:30 停止", WatchNotifyLogic.radioText(" ICRT ", "07:30"));
        assertEquals("鬧鐘 播放中，預計 07:30 停止", WatchNotifyLogic.radioText(null, "07:30"));
        assertEquals("", WatchNotifyLogic.clip(null));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 250; i++) sb.append('字');
        String clipped = WatchNotifyLogic.clip(sb.toString());
        assertEquals(WatchNotifyLogic.TEXT_MAX, clipped.length());
        assertTrue(clipped.endsWith("…"));
    }
}
