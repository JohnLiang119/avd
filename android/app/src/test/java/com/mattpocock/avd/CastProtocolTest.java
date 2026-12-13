package com.mattpocock.avd;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Map;

public class CastProtocolTest {

    // ---- Cast JSON ----

    @Test
    public void loadMessageCarriesUrlTypeAndTitle() throws Exception {
        JSONObject o = CastProtocol.load(3, "http://10.174.50.221:5000/cast/abc/v.mp4", "video/mp4", "中文 \"標題\"");
        assertEquals("LOAD", o.getString("type"));
        assertEquals(3, o.getInt("requestId"));
        assertTrue(o.getBoolean("autoplay"));
        JSONObject media = o.getJSONObject("media");
        assertEquals("http://10.174.50.221:5000/cast/abc/v.mp4", media.getString("contentId"));
        assertEquals("video/mp4", media.getString("contentType"));
        assertEquals("BUFFERED", media.getString("streamType"));
        assertEquals("中文 \"標題\"", media.getJSONObject("metadata").getString("title"));
        // 經 JSON 序列化後仍能完整還原（引號已被跳脫）
        assertEquals("中文 \"標題\"", new JSONObject(o.toString())
                .getJSONObject("media").getJSONObject("metadata").getString("title"));
    }

    @Test
    public void findsLaunchedAppInReceiverStatus() throws Exception {
        JSONObject status = new JSONObject("{\"type\":\"RECEIVER_STATUS\",\"requestId\":1,\"status\":{\"applications\":["
                + "{\"appId\":\"E8C28D3C\",\"transportId\":\"web-1\",\"sessionId\":\"s1\"},"
                + "{\"appId\":\"CC1AD845\",\"displayName\":\"Default Media Receiver\",\"transportId\":\"web-7\",\"sessionId\":\"s7\"}]}}");
        CastProtocol.AppInfo app = CastProtocol.findApp(status, CastProtocol.DEFAULT_MEDIA_RECEIVER);
        assertNotNull(app);
        assertEquals("web-7", app.transportId);
        assertEquals("s7", app.sessionId);
    }

    @Test
    public void appAbsentWhenReceiverIdle() throws Exception {
        assertNull(CastProtocol.findApp(new JSONObject("{\"status\":{\"volume\":{}}}"), CastProtocol.DEFAULT_MEDIA_RECEIVER));
        assertNull(CastProtocol.findApp(new JSONObject("{\"status\":{\"applications\":[]}}"), CastProtocol.DEFAULT_MEDIA_RECEIVER));
    }

    @Test
    public void parsesPlayingMediaStatus() throws Exception {
        CastProtocol.MediaState s = CastProtocol.parseMediaStatus(new JSONObject(
                "{\"type\":\"MEDIA_STATUS\",\"status\":[{\"mediaSessionId\":1,\"playerState\":\"PLAYING\","
                        + "\"currentTime\":28.7,\"media\":{\"duration\":54.2}}]}"));
        assertNotNull(s);
        assertEquals(1, s.mediaSessionId);
        assertEquals("PLAYING", s.playerState);
        assertEquals(28.7, s.currentTime, 1e-9);
        assertEquals(54.2, s.duration, 1e-9);
        assertFalse(s.isEnded());
    }

    @Test
    public void durationUnknownWhenMediaOmitted() throws Exception {
        CastProtocol.MediaState s = CastProtocol.parseMediaStatus(new JSONObject(
                "{\"status\":[{\"mediaSessionId\":1,\"playerState\":\"BUFFERING\",\"currentTime\":0}]}"));
        assertEquals(-1, s.duration, 1e-9);
    }

    @Test
    public void idleWithoutReasonIsNotEnded() throws Exception {
        // 載入前後的空檔電視會回報 IDLE 而沒有原因，不能當成播放結束（design.md D7）
        CastProtocol.MediaState s = CastProtocol.parseMediaStatus(new JSONObject(
                "{\"status\":[{\"mediaSessionId\":1,\"playerState\":\"IDLE\",\"currentTime\":0}]}"));
        assertFalse(s.isEnded());
    }

    @Test
    public void idleReasonsEndPlayback() throws Exception {
        for (String reason : Arrays.asList("FINISHED", "CANCELLED", "INTERRUPTED", "ERROR")) {
            CastProtocol.MediaState s = CastProtocol.parseMediaStatus(new JSONObject(
                    "{\"status\":[{\"mediaSessionId\":1,\"playerState\":\"IDLE\",\"idleReason\":\"" + reason + "\"}]}"));
            assertTrue(reason, s.isEnded());
            assertEquals(reason, "ERROR".equals(reason), s.isError());
        }
    }

    @Test
    public void emptyMediaStatusMeansNoMedia() throws Exception {
        assertNull(CastProtocol.parseMediaStatus(new JSONObject("{\"type\":\"MEDIA_STATUS\",\"status\":[]}")));
    }

    // ---- SSDP ----

    private static final String CHROMECAST_REPLY = "HTTP/1.1 200 OK\r\n"
            + "CACHE-CONTROL: max-age=1800\r\n"
            + "LOCATION: http://10.174.50.203:8008/ssdp/device-desc.xml\r\n"
            + "SERVER: Linux/3.14.0 UPnP/1.0 Chromecast/1.6.18\r\n"
            + "ST: urn:dial-multiscreen-org:service:dial:1\r\n"
            + "USN: uuid:3e1cc7c0-f4f3-1e27-f3f6-a2a3a6a12345::urn:dial-multiscreen-org:service:dial:1\r\n"
            + "\r\n";

    @Test
    public void parsesChromecastSsdpReply() {
        Map<String, String> h = CastProtocol.parseSsdpResponse(CHROMECAST_REPLY);
        assertNotNull(h);
        assertEquals("http://10.174.50.203:8008/ssdp/device-desc.xml", h.get("location"));
        assertTrue(CastProtocol.looksLikeChromecast(h));
        assertEquals("10.174.50.203", CastProtocol.hostOf(h.get("location")));
    }

    @Test
    public void netflixTargetIsNotChromecast() {
        // 實測同一台電視另有 Netflix 的 MDX 回應（9080 埠），不可列入選單
        Map<String, String> h = CastProtocol.parseSsdpResponse("HTTP/1.1 200 OK\r\n"
                + "LOCATION: http://10.174.50.203:9080\r\n"
                + "SERVER: Linux/4.9 UPnP/1.0 Netflix\r\n"
                + "ST: urn:mdx-netflix-com:service:target:3\r\n\r\n");
        assertFalse(CastProtocol.looksLikeChromecast(h));
    }

    @Test
    public void ignoresNonOkReplies() {
        assertNull(CastProtocol.parseSsdpResponse("NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n\r\n"));
        assertNull(CastProtocol.parseSsdpResponse(null));
    }

    @Test
    public void mSearchHasDialTarget() {
        String m = CastProtocol.mSearch(CastProtocol.SSDP_ST_DIAL);
        assertTrue(m.startsWith("M-SEARCH * HTTP/1.1\r\n"));
        assertTrue(m.contains("ST: urn:dial-multiscreen-org:service:dial:1\r\n"));
        assertTrue(m.endsWith("\r\n\r\n"));
    }

    @Test
    public void parsesDeviceDescription() {
        String xml = "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>"
                + "<deviceType>urn:dial-multiscreen-org:device:dial:1</deviceType>"
                + "<friendlyName>客廳 &amp; 電視</friendlyName><manufacturer>Xiaomi</manufacturer>"
                + "<modelName>MiTV-MSSP3</modelName><UDN>uuid:3e1cc7c0-f4f3-1e27</UDN></device></root>";
        CastProtocol.DeviceDescription d = CastProtocol.parseDeviceDescription(xml);
        assertEquals("客廳 & 電視", d.friendlyName);
        assertEquals("uuid:3e1cc7c0-f4f3-1e27", d.udn);
        assertEquals("MiTV-MSSP3", d.modelName);
    }

    // ---- 網段 ----

    @Test
    public void picksHotspotAddressNotCellular() {
        // F8 當熱點主機：rmnet（4G）在前，熱點介面在後 —— 必須挑熱點介面（design.md D4）
        String ip = CastProtocol.pickSameSubnet(Arrays.asList(
                new CastProtocol.LocalAddress("100.78.12.34", 30),
                new CastProtocol.LocalAddress("10.174.50.221", 24)), "10.174.50.203");
        assertEquals("10.174.50.221", ip);
    }

    @Test
    public void picksMostSpecificSubnet() {
        String ip = CastProtocol.pickSameSubnet(Arrays.asList(
                new CastProtocol.LocalAddress("10.1.2.3", 8),
                new CastProtocol.LocalAddress("10.174.50.221", 24)), "10.174.50.203");
        assertEquals("10.174.50.221", ip);
    }

    @Test
    public void noSameSubnetReturnsNull() {
        assertNull(CastProtocol.pickSameSubnet(Arrays.asList(
                new CastProtocol.LocalAddress("192.168.1.5", 24)), "10.174.50.203"));
        assertNull(CastProtocol.pickSameSubnet(Arrays.asList(
                new CastProtocol.LocalAddress("192.168.1.5", 24)), "not-an-ip"));
    }

    @Test
    public void ipv4ToLongValidates() {
        assertEquals(0xC0A80105L, CastProtocol.ipv4ToLong("192.168.1.5"));
        assertEquals(-1, CastProtocol.ipv4ToLong("256.1.1.1"));
        assertEquals(-1, CastProtocol.ipv4ToLong("1.2.3"));
    }

    // ---- Range ----

    @Test
    public void parsesOpenEndedRangeFromSeek() {
        // 實測快轉後電視送出的請求
        assertArrayEquals(new long[]{5046272, 10_499_999}, CastProtocol.parseRange("bytes=5046272-", 10_500_000));
    }

    @Test
    public void parsesClosedAndSuffixRanges() {
        assertArrayEquals(new long[]{0, 99}, CastProtocol.parseRange("bytes=0-99", 1000));
        assertArrayEquals(new long[]{900, 999}, CastProtocol.parseRange("bytes=-100", 1000));
        assertArrayEquals(new long[]{0, 999}, CastProtocol.parseRange("bytes=-5000", 1000));
        assertArrayEquals(new long[]{500, 999}, CastProtocol.parseRange("bytes=500-5000", 1000));
        assertArrayEquals(new long[]{0, 9}, CastProtocol.parseRange("bytes=0-9, 20-29", 1000));
    }

    @Test
    public void noRangeMeansWholeFile() {
        assertNull(CastProtocol.parseRange(null, 1000));
        assertNull(CastProtocol.parseRange("  ", 1000));
    }

    @Test
    public void unsatisfiableRanges() {
        long[] bad = {-1, -1};
        assertArrayEquals(bad, CastProtocol.parseRange("bytes=1000-", 1000));
        assertArrayEquals(bad, CastProtocol.parseRange("bytes=50-10", 1000));
        assertArrayEquals(bad, CastProtocol.parseRange("items=0-1", 1000));
        assertArrayEquals(bad, CastProtocol.parseRange("bytes=abc-", 1000));
        assertArrayEquals(bad, CastProtocol.parseRange("bytes=-", 1000));
    }

    // ---- MIME ----

    @Test
    public void mimeByExtension() {
        assertEquals("video/mp4", CastProtocol.mimeForName("a.MP4"));
        assertEquals("audio/mpeg", CastProtocol.mimeForName("song.mp3"));
        assertEquals("video/webm", CastProtocol.mimeForName("x.webm"));
        assertEquals("application/octet-stream", CastProtocol.mimeForName("noext"));
        assertEquals("mp4", CastProtocol.extensionForMime("video/mp4"));
        assertEquals("mp3", CastProtocol.extensionForMime("audio/mpeg"));
    }

    @Test
    public void seekCarriesPositionAndMediaSession() throws Exception {
        JSONObject o = CastProtocol.seek(9, 4, 125.5);
        assertEquals("SEEK", o.getString("type"));
        assertEquals(9, o.getInt("requestId"));
        assertEquals(4, o.getInt("mediaSessionId"));
        assertEquals(125.5, o.getDouble("currentTime"), 0.0001);
        assertFalse("不改變播放狀態", o.has("resumeState"));
    }

    @Test
    public void seekNeverGoesNegative() throws Exception {
        assertEquals(0.0, CastProtocol.seek(1, 1, -3).getDouble("currentTime"), 0.0001);
    }

    @Test
    public void setVolumeGoesToReceiverWithClampedLevel() throws Exception {
        JSONObject o = CastProtocol.setVolume(5, 0.35);
        assertEquals("SET_VOLUME", o.getString("type"));
        assertEquals(5, o.getInt("requestId"));
        assertEquals(0.35, o.getJSONObject("volume").getDouble("level"), 0.0001);
        assertFalse("只改音量大小，不碰靜音", o.getJSONObject("volume").has("muted"));
        assertEquals(1.0, CastProtocol.setVolume(1, 1.7).getJSONObject("volume").getDouble("level"), 0.0001);
        assertEquals(0.0, CastProtocol.setVolume(1, -0.2).getJSONObject("volume").getDouble("level"), 0.0001);
    }

    @Test
    public void setMutedOnlyTouchesMuted() throws Exception {
        JSONObject v = CastProtocol.setMuted(2, true).getJSONObject("volume");
        assertTrue(v.getBoolean("muted"));
        assertFalse("不改變音量大小", v.has("level"));
    }

    @Test
    public void parsesReceiverVolume() throws Exception {
        CastProtocol.Volume v = CastProtocol.parseReceiverVolume(new JSONObject(
                "{\"type\":\"RECEIVER_STATUS\",\"status\":{\"volume\":{\"level\":0.6,\"muted\":true,\"controlType\":\"attenuation\"}}}"));
        assertNotNull(v);
        assertEquals(0.6, v.level, 0.0001);
        assertTrue(v.muted);
    }

    @Test
    public void receiverStatusWithoutVolumeGivesNull() throws Exception {
        assertNull(CastProtocol.parseReceiverVolume(new JSONObject("{\"status\":{\"applications\":[]}}")));
        assertNull(CastProtocol.parseReceiverVolume(new JSONObject("{\"status\":{\"volume\":{\"muted\":false}}}")));
    }

    @Test
    public void loadCanStartFromPosition() throws Exception {
        JSONObject o = CastProtocol.load(3, "http://h/v.mp4", "audio/mp4", "t", 61.5);
        assertEquals(61.5, o.getDouble("currentTime"), 0.0001);
        assertEquals("audio/mp4", o.getJSONObject("media").getString("contentType"));
        assertEquals(0.0, CastProtocol.load(3, "http://h/v.mp4", "video/mp4", "t").getDouble("currentTime"), 0.0001);
        assertEquals(0.0, CastProtocol.load(3, "http://h/v.mp4", "video/mp4", "t", -4).getDouble("currentTime"), 0.0001);
    }

    @Test
    public void audioOnlyMimeDeclaresVideoAsAudio() {
        assertEquals("audio/mp4", CastProtocol.audioOnlyMime("video/mp4"));
        assertEquals("audio/webm", CastProtocol.audioOnlyMime("video/webm"));
        assertEquals("audio/mp4", CastProtocol.audioOnlyMime("video/x-matroska"));
        assertEquals("audio/mpeg", CastProtocol.audioOnlyMime("audio/mpeg"));
        assertEquals("audio/mp4", CastProtocol.audioOnlyMime(null));
    }
}
