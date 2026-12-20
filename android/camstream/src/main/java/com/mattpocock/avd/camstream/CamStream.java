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
 * 電視 → 手機：一行 UTF-8 JSON（app、version、name、width、height；proto 2 起加 proto、maxDecode、decoder），以 '\n' 結尾
 * 手機 → 電視：訊息 [型別 1B][長度 4B 大端序][內容]
 *   FORMAT  JSON {width,height,rotation,mirror}
 *   CONFIG  編碼器的 SPS/PPS
 *   FRAME   [旗標 1B][PTS 微秒 8B]([送出時間 毫秒 8B])[H.264 資料]
 *           旗標 bit0＝關鍵影格；bit1＝帶送出時間（只送給 proto ≥ 2 的接收端，live-camera-4k D3）
 *   STATE   JSON {recording}
 *   PING    （空）
 *   BYE     （空）
 *   AUDIO_CONFIG [取樣率 4B][聲道數 1B][AAC AudioSpecificConfig]（proto 3，screen-mirror-audio D1）
 *   AUDIO        [PTS 微秒 8B][AAC 封包]
 * 電視交握回應的 audio 為 true 時才送聲音；舊版接收端略過未知型別。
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
    public static final int TYPE_AUDIO_CONFIG = 7;
    public static final int TYPE_AUDIO = 8;

    public static final int FLAG_KEY_FRAME = 1;
    public static final int FLAG_SEND_TIME = 2;

    /** 協定版本：2 起影格可帶送出時間、交握回報 maxDecode（live-camera-4k）；3 起可收聲音（screen-mirror-audio）。 */
    public static final int PROTOCOL_VERSION = 3;

    /** 沒有送出時間時 {@link Frame#sendTimeMs} 的值。 */
    public static final long NO_TIME = -1;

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
        /** 手機送出當下的 System.currentTimeMillis()；沒有時為 {@link #NO_TIME}。 */
        public final long sendTimeMs;
        public final byte[] data;

        public Frame(boolean keyFrame, long ptsUs, long sendTimeMs, byte[] data) {
            this.keyFrame = keyFrame;
            this.ptsUs = ptsUs;
            this.sendTimeMs = sendTimeMs;
            this.data = data;
        }
    }

    /** 聲音格式（AUDIO_CONFIG）。 */
    public static final class AudioConfig {
        public final int sampleRate;
        public final int channels;
        /** AAC AudioSpecificConfig（解碼器的 csd-0）。 */
        public final byte[] csd;

        public AudioConfig(int sampleRate, int channels, byte[] csd) {
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.csd = csd;
        }
    }

    /** 一個聲音封包（AUDIO）。 */
    public static final class AudioPacket {
        public final long ptsUs;
        public final byte[] data;

        public AudioPacket(long ptsUs, byte[] data) {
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

    /** 不帶送出時間（proto 1 的格式，1.0.166 接收端看得懂）。 */
    public static byte[] encodeFrame(boolean keyFrame, long ptsUs, byte[] data, int offset, int length) {
        return encodeFrame(keyFrame, ptsUs, NO_TIME, data, offset, length);
    }

    /** sendTimeMs 為 {@link #NO_TIME} 時不帶送出時間。 */
    public static byte[] encodeFrame(boolean keyFrame, long ptsUs, long sendTimeMs, byte[] data, int offset, int length) {
        boolean withTime = sendTimeMs != NO_TIME;
        int header = withTime ? 17 : 9;
        byte[] out = new byte[header + length];
        out[0] = (byte) ((keyFrame ? FLAG_KEY_FRAME : 0) | (withTime ? FLAG_SEND_TIME : 0));
        putLong(out, 1, ptsUs);
        if (withTime) putLong(out, 9, sendTimeMs);
        System.arraycopy(data, offset, out, header, length);
        return out;
    }

    public static Frame decodeFrame(byte[] payload) throws IOException {
        if (payload.length < 9) throw new IOException("影格過短");
        boolean key = (payload[0] & FLAG_KEY_FRAME) != 0;
        boolean withTime = (payload[0] & FLAG_SEND_TIME) != 0;
        if (withTime && payload.length < 17) throw new IOException("影格過短");
        long pts = getLong(payload, 1);
        long sendTime = withTime ? getLong(payload, 9) : NO_TIME;
        int header = withTime ? 17 : 9;
        return new Frame(key, pts, sendTime, Arrays.copyOfRange(payload, header, payload.length));
    }

    /** 寫出前蓋上送出當下的時間；影格沒有預留送出時間欄位時不動。 */
    public static void stampSendTime(byte[] payload, long sendTimeMs) {
        if (payload != null && payload.length >= 17 && (payload[0] & FLAG_SEND_TIME) != 0) putLong(payload, 9, sendTimeMs);
    }

    // ---- 聲音（screen-mirror-audio D1）----

    public static byte[] encodeAudioConfig(int sampleRate, int channels, byte[] csd, int offset, int length) {
        byte[] out = new byte[5 + length];
        out[0] = (byte) (sampleRate >>> 24);
        out[1] = (byte) (sampleRate >>> 16);
        out[2] = (byte) (sampleRate >>> 8);
        out[3] = (byte) sampleRate;
        out[4] = (byte) channels;
        System.arraycopy(csd, offset, out, 5, length);
        return out;
    }

    public static AudioConfig decodeAudioConfig(byte[] payload) throws IOException {
        if (payload.length < 6) throw new IOException("聲音格式過短");
        int rate = ((payload[0] & 0xFF) << 24) | ((payload[1] & 0xFF) << 16) | ((payload[2] & 0xFF) << 8) | (payload[3] & 0xFF);
        int channels = payload[4] & 0xFF;
        if (rate < 8000 || rate > 192000 || channels < 1 || channels > 8) {
            throw new IOException("聲音格式不合法：" + rate + " Hz " + channels + " 聲道");
        }
        return new AudioConfig(rate, channels, Arrays.copyOfRange(payload, 5, payload.length));
    }

    public static byte[] encodeAudio(long ptsUs, byte[] data, int offset, int length) {
        byte[] out = new byte[8 + length];
        putLong(out, 0, ptsUs);
        System.arraycopy(data, offset, out, 8, length);
        return out;
    }

    public static AudioPacket decodeAudio(byte[] payload) throws IOException {
        if (payload.length < 9) throw new IOException("聲音封包過短");
        return new AudioPacket(getLong(payload, 0), Arrays.copyOfRange(payload, 8, payload.length));
    }

    private static void putLong(byte[] out, int at, long v) {
        for (int i = 0; i < 8; i++) out[at + i] = (byte) (v >>> (56 - 8 * i));
    }

    private static long getLong(byte[] in, int at) {
        long v = 0;
        for (int i = 0; i < 8; i++) v = (v << 8) | (in[at + i] & 0xFFL);
        return v;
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

    /**
     * 編碼位元率（live-camera-4k D5）：1080p 以下 寬×高×3，夾在 1～8 Mbps（1080p 約 6.2 Mbps）；
     * 超過 1080p 寬×高×2，夾在 8～20 Mbps（4K 約 16.6 Mbps）。
     */
    public static int bitrateFor(int width, int height) {
        long pixels = (long) width * height;
        if (pixels > 1920L * 1088) return (int) Math.max(8_000_000L, Math.min(20_000_000L, pixels * 2));
        return (int) Math.max(1_000_000L, Math.min(8_000_000L, pixels * 3));
    }

    /**
     * 編碼幀率上限（screen-mirror-av-sync D1）：超過 1080p（4K）為 30，其餘 60。
     * 電視 1080p 硬體解碼實測只跟得上約 80 fps，120 Hz 手機螢幕照送一定丟格。
     */
    public static int maxFpsFor(int width, int height) {
        return (long) width * height > 1920L * 1088 ? 30 : 60;
    }

    // ---- 尺寸與統計（live-camera-4k）----

    /** 「3840x2160」（也接受 × 與大寫 X）→ {寬, 高}；格式不對回傳 null。 */
    public static int[] parseSize(String text) {
        if (text == null) return null;
        String[] parts = text.trim().split("[xX×]");
        if (parts.length != 2) return null;
        try {
            int w = Integer.parseInt(parts[0].trim());
            int h = Integer.parseInt(parts[1].trim());
            return w > 0 && h > 0 ? new int[]{w, h} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** maxDecode（如「3840x2160」）是否容得下 w×h；不分直橫。 */
    public static boolean fits(String maxDecode, int w, int h) {
        int[] max = parseSize(maxDecode);
        if (max == null) return false;
        int longMax = Math.max(max[0], max[1]), shortMax = Math.min(max[0], max[1]);
        return Math.max(w, h) <= longMax && Math.min(w, h) <= shortMax;
    }

    /**
     * 把 w×h 的畫面等比例縮進框內（不放大），框依畫面方向決定：橫式 maxLong×maxShort、直式 maxShort×maxLong。
     * 寬高向下取到 16 的倍數（最小 16），硬體編碼器才接受（screen-mirror-hotspot D3）。
     */
    public static int[] fitWithin(int w, int h, int maxLong, int maxShort) {
        if (w <= 0 || h <= 0) return new int[]{align16(maxLong), align16(maxShort)};
        boolean portrait = h > w;
        int boxW = portrait ? maxShort : maxLong;
        int boxH = portrait ? maxLong : maxShort;
        double scale = Math.min(1.0, Math.min((double) boxW / w, (double) boxH / h));
        return new int[]{align16((int) Math.floor(w * scale)), align16((int) Math.floor(h * scale))};
    }

    private static int align16(int v) {
        return Math.max(16, v / 16 * 16);
    }

    /** 接收端每秒一行的統計（live-camera-4k）；elapsedMs 是這段統計的時間長度。 */
    public static String formatStats(int framesIn, int framesOut, int dropped, long bytes, long elapsedMs) {
        double sec = Math.max(1, elapsedMs) / 1000.0;
        return "統計 fps_in=" + Math.round(framesIn / sec)
                + " fps_out=" + Math.round(framesOut / sec)
                + " drop=" + dropped
                + " kbps=" + Math.round(bytes * 8 / 1000.0 / sec);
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
