package com.mattpocock.avd;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class CastMessageCodecTest {

    @Test
    public void encodesKnownBytesForConnect() {
        // 與 pychromecast／node-castv2 送出的 CONNECT 封包逐位元組相同
        byte[] body = CastMessageCodec.encode("sender-0", "receiver-0",
                "urn:x-cast:com.google.cast.tp.connection", "{\"type\":\"CONNECT\"}");
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        expected.write(0x08); expected.write(0x00);
        writeField(expected, 0x12, "sender-0");
        writeField(expected, 0x1a, "receiver-0");
        writeField(expected, 0x22, "urn:x-cast:com.google.cast.tp.connection");
        expected.write(0x28); expected.write(0x00);
        writeField(expected, 0x32, "{\"type\":\"CONNECT\"}");
        assertArrayEquals(expected.toByteArray(), body);
    }

    @Test
    public void roundTripsUtf8AndLongPayload() throws IOException {
        StringBuilder sb = new StringBuilder("{\"title\":\"中文標題 ");
        for (int i = 0; i < 300; i++) sb.append('x'); // 超過 127 位元組，長度需兩個 varint 位元組
        sb.append("\"}");
        byte[] body = CastMessageCodec.encode("sender-0", "web-5", CastProtocol.NS_MEDIA, sb.toString());
        CastMessageCodec.Message m = CastMessageCodec.decode(body);
        assertEquals("sender-0", m.sourceId);
        assertEquals("web-5", m.destinationId);
        assertEquals(CastProtocol.NS_MEDIA, m.namespace);
        assertEquals(sb.toString(), m.payloadUtf8);
    }

    @Test
    public void frameRoundTripsLength() throws IOException {
        byte[] body = new byte[70000];
        byte[] framed = CastMessageCodec.frame(body);
        assertEquals(70004, framed.length);
        assertEquals(70000, CastMessageCodec.frameLength(new byte[]{framed[0], framed[1], framed[2], framed[3]}));
    }

    @Test
    public void rejectsAbsurdFrameLength() {
        try {
            CastMessageCodec.frameLength(new byte[]{0x7f, 0, 0, 0});
            fail("超大長度應被拒絕");
        } catch (IOException expected) {
            // ok
        }
    }

    @Test
    public void skipsUnknownAndBinaryFields() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(0x08); b.write(0x00);
        writeField(b, 0x12, "receiver-0");
        writeField(b, 0x1a, "sender-0");
        writeField(b, 0x22, CastProtocol.NS_HEARTBEAT);
        b.write(0x28); b.write(0x01);            // payload_type = BINARY
        writeField(b, 0x3a, "\u0001\u0002");     // payload_binary
        b.write(0x45); b.write(new byte[4], 0, 4); // 未知欄位 8，wire type 5（32 位元）
        CastMessageCodec.Message m = CastMessageCodec.decode(b.toByteArray());
        assertEquals("receiver-0", m.sourceId);
        assertEquals(CastProtocol.NS_HEARTBEAT, m.namespace);
        assertNull(m.payloadUtf8);
    }

    @Test
    public void rejectsTruncatedBody() {
        byte[] body = CastMessageCodec.encode("a", "b", "c", "{}");
        byte[] cut = new byte[body.length - 1];
        System.arraycopy(body, 0, cut, 0, cut.length);
        try {
            CastMessageCodec.decode(cut);
            fail("截斷的封包應被拒絕");
        } catch (IOException expected) {
            // ok
        }
    }

    private static void writeField(ByteArrayOutputStream out, int key, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.write(key);
        CastMessageCodec.writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }
}
