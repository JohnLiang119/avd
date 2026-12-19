package com.mattpocock.avd.camstream;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 即時鏡頭經熱點傳到電視的封包格式（OpenSpec live-camera-hotspot design.md D2），手機（AVD）與電視（AVD 鏡頭接收）共用。
 *
 * 純 Java，不碰 Android 類別，以 JUnit 測試。
 *
 * <pre>
 * 手機 → 電視：開頭標記 "AVDCAM01"（8 位元組）
 * 電視 → 手機：一行 UTF-8 JSON（名稱、螢幕寬高），以 '\n' 結尾
 * 手機 → 電視：訊息 [型別 1B][長度 4B 大端序][內容]
 *   FORMAT  JSON {width,height,rotation,mirror}
 *   CONFIG  編碼器的 SPS/PPS
 *   FRAME   [旗標 1B][PTS 微秒 8B][H.264 資料]，旗標 bit0＝關鍵影格
 *   STATE   JSON {recording}
 *   PING    （空）
 *   BYE     （空）
 * </pre>
 */
public final class CamStream {

    public static final int PORT = 8765;
    public static final byte[] MAGIC = "AVDCAM01".getBytes(StandardCharsets.US_ASCII);
    /** 單一訊息上限；超過視為錯誤（避免被當成任意大小的記憶體配置）。 */
    public static final int MAX_MESSAGE = 8 * 1024 * 1024;
    /** 電視回應的一行 JSON 上限。 */
    public static final int MAX_HELLO = 4096;

    public static final int TYPE_FORMAT = 1;
    public static final int TYPE_CONFIG = 2;
    public static final int TYPE_FRAME = 3;
    public static final int TYPE_STATE = 4;
    public static final int TYPE_PING = 5;
    public static final int TYPE_BYE = 6;

    public static final int FLAG_KEY_FRAME = 1;

    private CamStream() {}

    /** 一則訊息。 */
    public static final class Message {
        public final int type;
        public final byte[] payload;

        public Message(int type, byte[] payload) {
            this.type = type;
            this.payload = payload == null ? new byte[0] : payload;
        }
    }

    /** 一個影格。 */
    public static final class Frame {
        public final boolean keyFrame;
        public final long ptsUs;
        public final byte[] data;

        public Frame(boolean keyFrame, long ptsUs, byte[] data) {
            this.keyFrame = keyFrame;
            this.ptsUs = ptsUs;
            this.data = data;
        }
    }

    // ---- 開頭標記與電視回應 ----

    public static void writeMagic(OutputStream out) throws IOException {
        out.write(MAGIC);
        out.flush();
    }

    /** 讀 8 位元組並比對開頭標記；不符回傳 false（接收端應關閉連線）。 */
    public static boolean readMagic(InputStream in) throws IOException {
        byte[] got = new byte[MAGIC.length];
        new DataInputStream(in).readFully(got);
        return Arrays.equals(got, MAGIC);
    }

    public static void writeHello(OutputStream out, String json) throws IOException {
        String line = json.replace('\n', ' ') + "\n";
        out.write(line.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** 讀電視回應的一行；超過上限或連線中斷丟出 IOException。 */
    public static String readHello(InputStream in) throws IOException {
        byte[] buf = new byte[MAX_HELLO];
        int n = 0;
        while (true) {
            int b = in.read();
            if (b < 0) throw new IOException("連線在回應前中斷");
            if (b == '\n') break;
            if (n >= buf.length) throw new IOException("回應過長");
            buf[n++] = (byte) b;
        }
        return new String(buf, 0, n, StandardCharsets.UTF_8);
    }

    // ---- 訊息 ----

    public static void writeMessage(DataOutputStream out, int type, byte[] payload) throws IOException {
        byte[] p = payload == null ? new byte[0] : payload;
        out.writeByte(type);
        out.writeInt(p.length);
        out.write(p);
    }

    public static Message readMessage(DataInputStream in) throws IOException {
        int type = in.readUnsignedByte();
        int length = in.readInt();
        if (length < 0 || length > MAX_MESSAGE) throw new IOException("訊息長度不合法：" + length);
        byte[] payload = new byte[length];
        in.readFully(payload);
        return new Message(type, payload);
    }

    public static byte[] encodeFrame(boolean keyFrame, long ptsUs, byte[] data, int offset, int length) {
        byte[] out = new byte[9 + length];
        out[0] = (byte) (keyFrame ? FLAG_KEY_FRAME : 0);
        for (int i = 0; i < 8; i++) out[1 + i] = (byte) (ptsUs >>> (56 - 8 * i));
        System.arraycopy(data, offset, out, 9, length);
        return out;
    }

    public static Frame decodeFrame(byte[] payload) throws IOException {
        if (payload.length < 9) throw new IOException("影格過短");
        boolean key = (payload[0] & FLAG_KEY_FRAME) != 0;
        long pts = 0;
        for (int i = 0; i < 8; i++) pts = (pts << 8) | (payload[1 + i] & 0xFFL);
        return new Frame(key, pts, Arrays.copyOfRange(payload, 9, payload.length));
    }

    // ---- SPS/PPS ----

    /**
     * 把編碼器的設定資料（Annex-B：00 00 00 01 + SPS、00 00 00 01 + PPS）拆成 {SPS, PPS}，各自保留開頭的起始碼，
     * 給解碼器的 csd-0／csd-1。找不到兩者時回傳 null（呼叫端改用整段當 csd-0）。
     */
    public static byte[][] splitParameterSets(byte[] config) {
        if (config == null) return null;
        int[] starts = new int[8];
        int n = 0;
        for (int i = 0; i + 3 < config.length && n < starts.length; i++) {
            if (config[i] == 0 && config[i + 1] == 0 && config[i + 2] == 0 && config[i + 3] == 1) {
                starts[n++] = i;
                i += 3;
            } else if (config[i] == 0 && config[i + 1] == 0 && config[i + 2] == 1) {
                starts[n++] = i;
                i += 2;
            }
        }
        byte[] sps = null, pps = null;
        for (int k = 0; k < n; k++) {
            int begin = starts[k];
            int end = k + 1 < n ? starts[k + 1] : config.length;
            int header = config[begin + 2] == 1 ? begin + 3 : begin + 4;
            if (header >= end) continue;
            int nalType = config[header] & 0x1F;
            byte[] unit = Arrays.copyOfRange(config, begin, end);
            if (nalType == 7 && sps == null) sps = unit;
            else if (nalType == 8 && pps == null) pps = unit;
        }
        return sps != null && pps != null ? new byte[][]{sps, pps} : null;
    }

    // ---- 畫面轉正（design.md D4）----

    /**
     * 影格（感光元件原始方向，寬 w 高 h）順時針轉 rotation 度後，放進 viewW×viewH 的畫面（等比例、置中、留黑邊），
     * 回傳「轉向前」的影格應該縮放成的寬高 {寬, 高}。
     *
     * TextureView 預設把影格撐滿整個畫面；把它以中心縮放成這個大小、再以中心旋轉，就得到正確的轉正結果。
     */
    public static float[] fitBeforeRotation(int w, int h, int rotation, int viewW, int viewH) {
        if (w <= 0 || h <= 0 || viewW <= 0 || viewH <= 0) return new float[]{viewW, viewH};
        boolean swap = isQuarterTurn(rotation);
        float cw = swap ? h : w; // 轉向後的內容寬高
        float ch = swap ? w : h;
        float scale = Math.min(viewW / cw, viewH / ch);
        float dw = cw * scale;
        float dh = ch * scale;
        return swap ? new float[]{dh, dw} : new float[]{dw, dh};
    }

    /** 角度正規化成 0、90、180、270。 */
    public static int normalizeRotation(int rotation) {
        int r = ((rotation % 360) + 360) % 360;
        return (r + 45) / 90 % 4 * 90;
    }

    public static boolean isQuarterTurn(int rotation) {
        int r = normalizeRotation(rotation);
        return r == 90 || r == 270;
    }

    /** 編碼位元率：寬×高×30×0.1，夾在 1～8 Mbps（design.md D3）。 */
    public static int bitrateFor(int width, int height) {
        long bps = (long) width * height * 3;
        return (int) Math.max(1_000_000L, Math.min(8_000_000L, bps));
    }

    /** 某 /24 網段內要嘗試的位址（略過自己、.0 與 .255），自己附近的位址先試。 */
    public static String[] subnetCandidates(String ownIpv4) {
        String[] parts = ownIpv4 == null ? new String[0] : ownIpv4.split("\\.");
        if (parts.length != 4) return new String[0];
        int own;
        try {
            own = Integer.parseInt(parts[3]);
        } catch (NumberFormatException e) {
            return new String[0];
        }
        String prefix = parts[0] + "." + parts[1] + "." + parts[2] + ".";
        String[] out = new String[253];
        int n = 0;
        for (int d = 1; d < 255 && n < out.length; d++) {
            int[] around = {own + d, own - d};
            for (int host : around) {
                if (host >= 1 && host <= 254 && host != own && n < out.length) out[n++] = prefix + host;
            }
        }
        return Arrays.copyOf(out, n);
    }
}
