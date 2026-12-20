package com.mattpocock.avd.camstream;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;

public class CamStreamTest {

    @Test
    public void magicRoundTripAndRejectsOthers() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CamStream.writeMagic(out);
        assertTrue(CamStream.readMagic(new ByteArrayInputStream(out.toByteArray())));
        assertFalse(CamStream.readMagic(new ByteArrayInputStream("GET / HT".getBytes(StandardCharsets.US_ASCII))));
    }

    @Test
    public void helloIsOneLine() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CamStream.writeHello(out, "{\"name\":\"小米\nTV\"}");
        String line = CamStream.readHello(new ByteArrayInputStream(out.toByteArray()));
        assertEquals("{\"name\":\"小米 TV\"}", line);
    }

    @Test(expected = IOException.class)
    public void helloTooLongFails() throws Exception {
        byte[] big = new byte[CamStream.MAX_HELLO + 10];
        Arrays.fill(big, (byte) 'a');
        CamStream.readHello(new ByteArrayInputStream(big));
    }

    @Test
    public void messagesRoundTrip() throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        CamStream.writeMessage(out, CamStream.TYPE_CONFIG, new byte[]{0, 0, 0, 1, 0x67});
        CamStream.writeMessage(out, CamStream.TYPE_PING, null);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(buf.toByteArray()));
        CamStream.Message a = CamStream.readMessage(in);
        assertEquals(CamStream.TYPE_CONFIG, a.type);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x67}, a.payload);
        CamStream.Message b = CamStream.readMessage(in);
        assertEquals(CamStream.TYPE_PING, b.type);
        assertEquals(0, b.payload.length);
    }

    @Test(expected = IOException.class)
    public void rejectsOversizedMessage() throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buf);
        out.writeByte(CamStream.TYPE_FRAME);
        out.writeInt(CamStream.MAX_MESSAGE + 1);
        CamStream.readMessage(new DataInputStream(new ByteArrayInputStream(buf.toByteArray())));
    }

    @Test
    public void frameRoundTrip() throws Exception {
        byte[] data = {9, 8, 7, 6, 5};
        byte[] payload = CamStream.encodeFrame(true, 1234567890123L, data, 1, 3);
        CamStream.Frame f = CamStream.decodeFrame(payload);
        assertTrue(f.keyFrame);
        assertEquals(1234567890123L, f.ptsUs);
        assertArrayEquals(new byte[]{8, 7, 6}, f.data);
        assertFalse(CamStream.decodeFrame(CamStream.encodeFrame(false, -1, data, 0, 0)).keyFrame);
        assertEquals(CamStream.NO_TIME, f.sendTimeMs);
        assertEquals(9 + 3, payload.length); // proto 1 格式不變，1.0.166 接收端看得懂
    }

    @Test
    public void frameWithSendTime() throws Exception {
        byte[] data = {1, 2, 3, 4};
        byte[] payload = CamStream.encodeFrame(false, 42L, 1797494709123L, data, 0, 4);
        assertEquals(17 + 4, payload.length);
        CamStream.Frame f = CamStream.decodeFrame(payload);
        assertFalse(f.keyFrame);
        assertEquals(42L, f.ptsUs);
        assertEquals(1797494709123L, f.sendTimeMs);
        assertArrayEquals(data, f.data);
        CamStream.Frame k = CamStream.decodeFrame(CamStream.encodeFrame(true, 7L, 5L, data, 0, 0));
        assertTrue(k.keyFrame);
        assertEquals(5L, k.sendTimeMs);
        assertEquals(0, k.data.length);
    }

    @Test
    public void stampSendTimeOnlyWhenReserved() throws Exception {
        byte[] data = {1, 2};
        byte[] withTime = CamStream.encodeFrame(true, 1L, 0L, data, 0, 2);
        CamStream.stampSendTime(withTime, 99L);
        assertEquals(99L, CamStream.decodeFrame(withTime).sendTimeMs);
        assertArrayEquals(data, CamStream.decodeFrame(withTime).data);
        byte[] without = CamStream.encodeFrame(true, 1L, data, 0, 2);
        byte[] copy = without.clone();
        CamStream.stampSendTime(without, 99L);
        assertArrayEquals(copy, without);
    }

    @Test(expected = java.io.IOException.class)
    public void frameWithSendTimeTooShort() throws Exception {
        CamStream.decodeFrame(new byte[]{CamStream.FLAG_SEND_TIME, 0, 0, 0, 0, 0, 0, 0, 0, 1});
    }

    @Test
    public void parseSizeAndFits() {
        assertArrayEquals(new int[]{3840, 2160}, CamStream.parseSize("3840x2160"));
        assertArrayEquals(new int[]{1920, 1080}, CamStream.parseSize(" 1920×1080 "));
        assertArrayEquals(new int[]{4096, 2160}, CamStream.parseSize("4096X2160"));
        assertNull(CamStream.parseSize(""));
        assertNull(CamStream.parseSize(null));
        assertNull(CamStream.parseSize("3840"));
        assertNull(CamStream.parseSize("0x100"));
        assertNull(CamStream.parseSize("axb"));
        assertTrue(CamStream.fits("3840x2160", 3840, 2160));
        assertTrue(CamStream.fits("3840x2160", 2160, 3840));
        assertTrue(CamStream.fits("4096x2160", 3840, 2160));
        assertFalse(CamStream.fits("1920x1080", 3840, 2160));
        assertFalse(CamStream.fits(null, 1920, 1080));
    }

    @Test
    public void statsLine() {
        assertEquals("統計 fps_in=30 fps_out=29 drop=1 kbps=15200",
                CamStream.formatStats(30, 29, 1, 1_900_000, 1000));
        // 2 秒的統計換算成每秒
        assertEquals("統計 fps_in=30 fps_out=30 drop=0 kbps=8000",
                CamStream.formatStats(60, 60, 0, 2_000_000, 2000));
        assertEquals("統計 fps_in=0 fps_out=0 drop=0 kbps=0", CamStream.formatStats(0, 0, 0, 0, 0));
    }

    @Test
    public void fitLandscapeFillsTv() {
        // 手機橫拿：1920x1080 影格不轉，剛好填滿 1920x1080 電視
        assertArrayEquals(new float[]{1920, 1080}, CamStream.fitBeforeRotation(1920, 1080, 0, 1920, 1080), 0.01f);
        assertArrayEquals(new float[]{1920, 1080}, CamStream.fitBeforeRotation(1920, 1080, 180, 1920, 1080), 0.01f);
    }

    @Test
    public void fitPortraitIsPillarboxed() {
        // 手機直拿：轉 90 度後是 1080x1920 的直式內容，放進 1920x1080 → 高 1080、寬 607.5，
        // 轉向前的大小是 {1080, 607.5}
        float[] s = CamStream.fitBeforeRotation(1920, 1080, 90, 1920, 1080);
        assertEquals(1080f, s[0], 0.01f);
        assertEquals(607.5f, s[1], 0.01f);
        float[] t = CamStream.fitBeforeRotation(1920, 1080, 270, 1920, 1080);
        assertArrayEquals(s, t, 0.01f);
    }

    @Test
    public void normalizesRotation() {
        assertEquals(0, CamStream.normalizeRotation(0));
        assertEquals(90, CamStream.normalizeRotation(-270));
        assertEquals(270, CamStream.normalizeRotation(-90));
        assertEquals(0, CamStream.normalizeRotation(360));
        assertTrue(CamStream.isQuarterTurn(270));
        assertFalse(CamStream.isQuarterTurn(180));
    }

    @Test
    public void bitrateIsClamped() {
        assertEquals(6_220_800, CamStream.bitrateFor(1920, 1080));
        assertEquals(2_764_800, CamStream.bitrateFor(1280, 720));
        assertEquals(1_000_000, CamStream.bitrateFor(320, 240));
        assertEquals(16_588_800, CamStream.bitrateFor(3840, 2160));
        assertEquals(8_000_000, CamStream.bitrateFor(2560, 1440));
        assertEquals(17_694_720, CamStream.bitrateFor(4096, 2160));
        assertEquals(20_000_000, CamStream.bitrateFor(8000, 4000));
    }

    @Test
    public void subnetCandidatesStartNearOwnAddress() {
        String[] c = CamStream.subnetCandidates("10.18.238.177");
        assertEquals(253, c.length);
        assertEquals("10.18.238.178", c[0]);
        assertEquals("10.18.238.176", c[1]);
        HashSet<String> set = new HashSet<>(Arrays.asList(c));
        assertEquals(253, set.size());
        assertFalse(set.contains("10.18.238.177"));
        assertFalse(set.contains("10.18.238.0"));
        assertFalse(set.contains("10.18.238.255"));
        assertTrue(set.contains("10.18.238.203"));
        assertEquals(0, CamStream.subnetCandidates("bad").length);
    }

    @Test
    public void splitsSpsAndPps() {
        byte[] config = {0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1f, 0, 0, 0, 1, 0x68, (byte) 0xce, 0x3c, (byte) 0x80};
        byte[][] parts = CamStream.splitParameterSets(config);
        assertNotNull(parts);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1f}, parts[0]);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0x68, (byte) 0xce, 0x3c, (byte) 0x80}, parts[1]);
        // 三位元組起始碼也可以
        byte[][] short3 = CamStream.splitParameterSets(new byte[]{0, 0, 1, 0x67, 1, 0, 0, 1, 0x68, 2});
        assertNotNull(short3);
        assertArrayEquals(new byte[]{0, 0, 1, 0x68, 2}, short3[1]);
        assertNull(CamStream.splitParameterSets(new byte[]{0, 0, 0, 1, 0x67, 1}));
        assertNull(CamStream.splitParameterSets(null));
    }

    @Test
    public void fitWithinScreen() {
        // POCO F8 Ultra 直式 1220x2712 → 框 1080x1920
        assertArrayEquals(new int[]{848, 1920}, CamStream.fitWithin(1220, 2712, 1920, 1080));
        // 轉橫 2712x1220 → 框 1920x1080
        assertArrayEquals(new int[]{1920, 848}, CamStream.fitWithin(2712, 1220, 1920, 1080));
        // 比框小的不放大，只取 16 的倍數
        assertArrayEquals(new int[]{720, 1280}, CamStream.fitWithin(720, 1280, 1920, 1080));
        assertArrayEquals(new int[]{1920, 1072}, CamStream.fitWithin(1920, 1080, 1920, 1080));
        assertArrayEquals(new int[]{16, 16}, CamStream.fitWithin(5, 5, 1920, 1080));
        assertArrayEquals(new int[]{1920, 1072}, CamStream.fitWithin(0, 0, 1920, 1080));
    }

    @Test
    public void audioConfigRoundTrip() throws Exception {
        byte[] asc = {0x11, (byte) 0x90}; // AAC-LC 48 kHz 立體聲
        byte[] payload = CamStream.encodeAudioConfig(48000, 2, asc, 0, asc.length);
        assertEquals(5 + 2, payload.length);
        CamStream.AudioConfig c = CamStream.decodeAudioConfig(payload);
        assertEquals(48000, c.sampleRate);
        assertEquals(2, c.channels);
        assertArrayEquals(asc, c.csd);
    }

    @Test(expected = java.io.IOException.class)
    public void audioConfigRejectsBadRate() throws Exception {
        CamStream.decodeAudioConfig(CamStream.encodeAudioConfig(0, 2, new byte[]{1}, 0, 1));
    }

    @Test
    public void audioPacketRoundTrip() throws Exception {
        byte[] aac = {9, 8, 7, 6, 5};
        byte[] payload = CamStream.encodeAudio(123_456_789_012L, aac, 1, 3);
        CamStream.AudioPacket p = CamStream.decodeAudio(payload);
        assertEquals(123_456_789_012L, p.ptsUs);
        assertArrayEquals(new byte[]{8, 7, 6}, p.data);
    }

    @Test
    public void protocolSupportsAudio() {
        assertTrue(CamStream.PROTOCOL_VERSION >= 3);
        assertEquals(7, CamStream.TYPE_AUDIO_CONFIG);
        assertEquals(8, CamStream.TYPE_AUDIO);
    }

    @Test
    public void frameRateCap() {
        assertEquals(60, CamStream.maxFpsFor(1920, 848));
        assertEquals(60, CamStream.maxFpsFor(848, 1920));
        assertEquals(60, CamStream.maxFpsFor(1920, 1080));
        assertEquals(30, CamStream.maxFpsFor(3840, 2160));
        assertEquals(30, CamStream.maxFpsFor(2160, 3840));
    }
}
