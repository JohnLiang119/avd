package com.mattpocock.avd;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;

/**
 * 讀 MP4 檔頭判斷聲音編碼（OpenSpec cast-audio-aac D2）。純 Java，JUnit 直接測。
 *
 * 不用系統的 MediaExtractor：舊版 Android 認不得 E-AC-3 軌，而這裡正是要找出它。
 * 只讀各 box 的檔頭與少數欄位，不載入整個 moov；yt-dlp 合併的檔案 moov 可能在檔尾，所以用隨機存取。
 */
final class Mp4Audio {

    private Mp4Audio() {
    }

    /** 可隨機存取的檔案內容。 */
    interface Source {
        long size() throws IOException;

        /** 從 position 讀滿 length 個位元組；讀不滿時丟 IOException。 */
        void readFully(long position, byte[] dst, int offset, int length) throws IOException;
    }

    static final class Info {
        /** 第一條聲音軌的編碼四字碼（mp4a、ec-3、ac-3…）；沒有聲音軌為空字串。 */
        final String audioCodec;
        final boolean hasVideo;
        /** 片長（毫秒）；不明為 -1。 */
        final long durationMs;

        Info(String audioCodec, boolean hasVideo, long durationMs) {
            this.audioCodec = audioCodec;
            this.hasVideo = hasVideo;
            this.durationMs = durationMs;
        }
    }

    /** 電視的 Cast 播放器不支援、投放後會沒有聲音的編碼：E-AC-3 與 AC-3。 */
    static boolean needsAacForTv(String codec) {
        return "ec-3".equals(codec) || "ac-3".equals(codec);
    }

    /** 給使用者看的編碼名稱。 */
    static String label(String codec) {
        if (codec == null || codec.isEmpty()) return "";
        switch (codec) {
            case "ec-3":
                return "E-AC-3（杜比數位 Plus）";
            case "ac-3":
                return "AC-3（杜比數位）";
            case "mp4a":
                return "AAC";
            default:
                return codec;
        }
    }

    static Source of(final FileChannel channel) {
        return new Source() {
            @Override
            public long size() throws IOException {
                return channel.size();
            }

            @Override
            public void readFully(long position, byte[] dst, int offset, int length) throws IOException {
                ByteBuffer buf = ByteBuffer.wrap(dst, offset, length);
                long pos = position;
                while (buf.hasRemaining()) {
                    int n = channel.read(buf, pos);
                    if (n <= 0) throw new IOException("檔案不完整");
                    pos += n;
                }
            }
        };
    }

    static Source of(final byte[] data) {
        return new Source() {
            @Override
            public long size() {
                return data.length;
            }

            @Override
            public void readFully(long position, byte[] dst, int offset, int length) throws IOException {
                if (position < 0 || length < 0 || position + length > data.length) throw new IOException("檔案不完整");
                System.arraycopy(data, (int) position, dst, offset, length);
            }
        };
    }

    /** 讀取檔頭。不是 MP4、檔案不完整或結構不合理時丟 IOException。 */
    static Info probe(Source src) throws IOException {
        return new Parser(src).parse();
    }

    private static final class Box {
        String type;
        /** 內容（檔頭之後）的起點與整個 box 的終點。 */
        long body;
        long end;
    }

    private static final class Parser {
        /** 走訪的 box 總數上限：正常檔案頂多數百個，超過視為壞檔，避免卡住。 */
        private static final int MAX_BOXES = 20_000;

        private final Source src;
        private final byte[] buf = new byte[32];
        private int visited;

        private String audioCodec;
        private boolean hasVideo;
        private long durationMs = -1;

        Parser(Source src) {
            this.src = src;
        }

        Info parse() throws IOException {
            long size = src.size();
            boolean foundMoov = false;
            long pos = 0;
            while (pos < size) {
                Box box = readBox(pos, size, true);
                if ("moov".equals(box.type)) {
                    parseMoov(box);
                    foundMoov = true;
                    break;
                }
                pos = box.end;
            }
            if (!foundMoov) throw new IOException("不是 MP4（找不到 moov）");
            return new Info(audioCodec == null ? "" : audioCodec, hasVideo, durationMs);
        }

        /** 讀 pos 處的 box 檔頭；limit 是上一層的終點。 */
        private Box readBox(long pos, long limit, boolean topLevel) throws IOException {
            if (++visited > MAX_BOXES) throw new IOException("MP4 結構異常（box 過多）");
            if (limit - pos < 8) throw new IOException("MP4 結構異常（box 不完整）");
            src.readFully(pos, buf, 0, 8);
            long size = u32(0);
            long header = 8;
            if (size == 1) {
                if (limit - pos < 16) throw new IOException("MP4 結構異常（box 不完整）");
                src.readFully(pos + 8, buf, 8, 8);
                size = u64(8);
                header = 16;
            } else if (size == 0) {
                size = limit - pos; // 延伸到上一層的結尾
            }
            for (int i = 4; i < 8; i++) {
                int c = buf[i] & 0xff;
                // 四字碼是可見字元（另有 0xA9 開頭的 iTunes 標籤）；不是的話這不是 MP4
                if (topLevel && (c < 0x20 || c > 0x7e)) throw new IOException("不是 MP4");
            }
            if (size < header || size > limit - pos) throw new IOException("MP4 結構異常（box 大小不合理）");
            Box box = new Box();
            box.type = new String(buf, 4, 4, StandardCharsets.ISO_8859_1);
            box.body = pos + header;
            box.end = pos + size;
            return box;
        }

        /** 在 parent 的內容裡找第一個指定類型的子 box；沒有回 null。 */
        private Box child(Box parent, String type) throws IOException {
            long pos = parent.body;
            while (pos < parent.end) {
                Box box = readBox(pos, parent.end, false);
                if (type.equals(box.type)) return box;
                pos = box.end;
            }
            return null;
        }

        private void parseMoov(Box moov) throws IOException {
            long pos = moov.body;
            while (pos < moov.end) {
                Box box = readBox(pos, moov.end, false);
                if ("mvhd".equals(box.type)) {
                    parseMvhd(box);
                } else if ("trak".equals(box.type)) {
                    parseTrak(box);
                }
                pos = box.end;
            }
        }

        private void parseMvhd(Box mvhd) throws IOException {
            long len = mvhd.end - mvhd.body;
            if (len < 20) return;
            src.readFully(mvhd.body, buf, 0, 1);
            int version = buf[0] & 0xff;
            long timescale;
            long duration;
            if (version == 0) {
                // 版本與旗標 4、建立與修改時間各 4、時間單位 4、片長 4
                src.readFully(mvhd.body + 12, buf, 0, 8);
                timescale = u32(0);
                duration = u32(4);
                if (duration == 0xffffffffL) return; // 不明
            } else if (version == 1 && len >= 32) {
                // 建立與修改時間各 8、時間單位 4、片長 8
                src.readFully(mvhd.body + 20, buf, 0, 12);
                timescale = u32(0);
                duration = u64(4);
                if (duration < 0) return; // 0xFFFF…：不明
            } else {
                return;
            }
            if (timescale <= 0 || duration <= 0) return;
            durationMs = duration / timescale * 1000 + duration % timescale * 1000 / timescale;
        }

        private void parseTrak(Box trak) throws IOException {
            Box mdia = child(trak, "mdia");
            if (mdia == null) return;
            Box hdlr = child(mdia, "hdlr");
            if (hdlr == null || hdlr.end - hdlr.body < 12) return;
            // 版本與旗標 4、保留 4、類型 4
            src.readFully(hdlr.body + 8, buf, 0, 4);
            String handler = new String(buf, 0, 4, StandardCharsets.ISO_8859_1);
            if ("vide".equals(handler)) {
                hasVideo = true;
                return;
            }
            if (!"soun".equals(handler) || audioCodec != null) return;
            Box minf = child(mdia, "minf");
            Box stbl = minf == null ? null : child(minf, "stbl");
            Box stsd = stbl == null ? null : child(stbl, "stsd");
            if (stsd == null || stsd.end - stsd.body < 16) return;
            // 版本與旗標 4、項目數 4，接著第一個項目：大小 4、編碼四字碼 4
            src.readFully(stsd.body + 4, buf, 0, 12);
            if (u32(0) == 0) return;
            audioCodec = new String(buf, 8, 4, StandardCharsets.ISO_8859_1);
        }

        private long u32(int offset) {
            return ((buf[offset] & 0xffL) << 24) | ((buf[offset + 1] & 0xffL) << 16)
                    | ((buf[offset + 2] & 0xffL) << 8) | (buf[offset + 3] & 0xffL);
        }

        /** 超過 63 位元的值會變成負數，呼叫端當作不合理處理。 */
        private long u64(int offset) {
            return (u32(offset) << 32) | u32(offset + 4);
        }
    }
}
