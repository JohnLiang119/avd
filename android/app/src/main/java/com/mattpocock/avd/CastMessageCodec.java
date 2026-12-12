package com.mattpocock.avd;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Cast 協定的封包編解碼 —— 純函式，不碰網路與 Android API，供 JUnit 釘住（design.md D1、D9）。
 *
 * 電視 8009 埠上交換的每一則訊息是「4 位元組大端長度 + Protobuf 編碼的 CastMessage」。
 * CastMessage 只有下列欄位，手寫編解碼即可，不必為此引入 Protobuf 函式庫：
 *
 * <pre>
 *   1 protocol_version  enum    固定 0（CASTV2_1_0）
 *   2 source_id         string  例如 sender-0
 *   3 destination_id    string  例如 receiver-0，或接收器 App 的 transportId
 *   4 namespace         string  例如 urn:x-cast:com.google.cast.media
 *   5 payload_type      enum    0 = STRING（本實作只收發 JSON 字串）
 *   6 payload_utf8      string  JSON 內容
 *   7 payload_binary    bytes   本實作不使用，解碼時略過
 * </pre>
 */
final class CastMessageCodec {

    /** 單一封包的長度上限。正常訊息為數 KB；超過即視為資料錯亂，避免配置巨大陣列。 */
    static final int MAX_FRAME_BYTES = 1 << 20;

    private CastMessageCodec() {}

    /** 解碼後的訊息。payload 只保留 UTF-8 字串；二進位內容的訊息 payloadUtf8 為 null。 */
    static final class Message {
        final String sourceId;
        final String destinationId;
        final String namespace;
        final String payloadUtf8;

        Message(String sourceId, String destinationId, String namespace, String payloadUtf8) {
            this.sourceId = sourceId;
            this.destinationId = destinationId;
            this.namespace = namespace;
            this.payloadUtf8 = payloadUtf8;
        }
    }

    /** 編出 CastMessage 本體（不含長度前綴）。 */
    static byte[] encode(String sourceId, String destinationId, String namespace, String payloadUtf8) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeVarintField(out, 1, 0);
        writeStringField(out, 2, sourceId);
        writeStringField(out, 3, destinationId);
        writeStringField(out, 4, namespace);
        writeVarintField(out, 5, 0);
        writeStringField(out, 6, payloadUtf8);
        return out.toByteArray();
    }

    /** 在本體前加上 4 位元組大端長度，成為可直接寫入連線的封包。 */
    static byte[] frame(byte[] body) {
        byte[] out = new byte[body.length + 4];
        out[0] = (byte) (body.length >>> 24);
        out[1] = (byte) (body.length >>> 16);
        out[2] = (byte) (body.length >>> 8);
        out[3] = (byte) body.length;
        System.arraycopy(body, 0, out, 4, body.length);
        return out;
    }

    /** 由 4 位元組大端長度取出本體長度；超出合理範圍即丟出例外。 */
    static int frameLength(byte[] header) throws IOException {
        int len = ((header[0] & 0xff) << 24) | ((header[1] & 0xff) << 16)
                | ((header[2] & 0xff) << 8) | (header[3] & 0xff);
        if (len < 0 || len > MAX_FRAME_BYTES) {
            throw new IOException("Cast 封包長度不合理：" + len);
        }
        return len;
    }

    /** 解碼 CastMessage 本體。未知欄位依 wire type 略過，以容忍協定日後新增欄位。 */
    static Message decode(byte[] body) throws IOException {
        String source = null, dest = null, ns = null, payload = null;
        int[] pos = {0};
        while (pos[0] < body.length) {
            long key = readVarint(body, pos);
            int field = (int) (key >>> 3);
            int wire = (int) (key & 0x7);
            switch (wire) {
                case 0:
                    readVarint(body, pos);
                    break;
                case 2: {
                    int len = (int) readVarint(body, pos);
                    if (len < 0 || pos[0] + len > body.length) {
                        throw new IOException("Cast 封包欄位長度超出範圍");
                    }
                    String value = (field >= 2 && field <= 4 || field == 6)
                            ? new String(body, pos[0], len, StandardCharsets.UTF_8) : null;
                    pos[0] += len;
                    if (field == 2) source = value;
                    else if (field == 3) dest = value;
                    else if (field == 4) ns = value;
                    else if (field == 6) payload = value;
                    break;
                }
                case 1:
                    skip(body, pos, 8);
                    break;
                case 5:
                    skip(body, pos, 4);
                    break;
                default:
                    throw new IOException("Cast 封包含不支援的 wire type：" + wire);
            }
        }
        return new Message(source, dest, ns, payload);
    }

    private static void writeVarintField(ByteArrayOutputStream out, int field, long value) {
        writeVarint(out, ((long) field << 3));
        writeVarint(out, value);
    }

    private static void writeStringField(ByteArrayOutputStream out, int field, String value) {
        byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
        writeVarint(out, ((long) field << 3) | 2);
        writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    static void writeVarint(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7FL) != 0) {
            out.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
    }

    static long readVarint(byte[] buf, int[] pos) throws IOException {
        long result = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (pos[0] >= buf.length) throw new IOException("Cast 封包在 varint 中途結束");
            int b = buf[pos[0]++] & 0xff;
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return result;
        }
        throw new IOException("Cast 封包的 varint 過長");
    }

    private static void skip(byte[] buf, int[] pos, int n) throws IOException {
        if (pos[0] + n > buf.length) throw new IOException("Cast 封包在固定長度欄位中途結束");
        pos[0] += n;
    }
}
