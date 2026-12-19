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
        assertEquals(8_000_000, CamStream.bitrateFor(3840, 2160));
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
}
