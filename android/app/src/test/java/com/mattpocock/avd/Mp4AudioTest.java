package com.mattpocock.avd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

public class Mp4AudioTest {

    // ── 組出測試用的 MP4 ──

    private static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    private static byte[] u32(long v) {
        return new byte[]{(byte) (v >>> 24), (byte) (v >>> 16), (byte) (v >>> 8), (byte) v};
    }

    private static byte[] u64(long v) {
        return cat(u32(v >>> 32), u32(v));
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] box(String type, byte[]... body) {
        byte[] content = cat(body);
        return cat(u32(8 + content.length), ascii(type), content);
    }

    /** 64 位元大小的 box（size 欄位為 1，後面接 8 個位元組的實際大小）。 */
    private static byte[] box64(String type, byte[]... body) {
        byte[] content = cat(body);
        return cat(u32(1), ascii(type), u64(16 + content.length), content);
    }

    private static byte[] mvhd(long timescale, long duration) {
        return box("mvhd", u32(0), u32(0), u32(0), u32(timescale), u32(duration), new byte[80]);
    }

    private static byte[] mvhd1(long timescale, long duration) {
        return box("mvhd", u32(1L << 24), u64(0), u64(0), u32(timescale), u64(duration), new byte[80]);
    }

    private static byte[] hdlr(String handler) {
        return box("hdlr", u32(0), u32(0), ascii(handler), new byte[12], ascii("Handler\0"));
    }

    private static byte[] stsd(String... codecs) {
        byte[] entries = new byte[0];
        for (String codec : codecs) entries = cat(entries, box(codec, new byte[28]));
        return box("stsd", u32(0), u32(codecs.length), entries);
    }

    private static byte[] trak(String handler, String... codecs) {
        return box("trak",
                box("tkhd", new byte[84]),
                box("mdia",
                        box("mdhd", new byte[24]),
                        hdlr(handler),
                        box("minf",
                                box("smhd", new byte[8]),
                                box("dinf", new byte[20]),
                                box("stbl", stsd(codecs), box("stts", new byte[8])))));
    }

    private static final byte[] FTYP = box("ftyp", ascii("isom"), u32(512), ascii("isomiso2avc1mp41"));
    private static final byte[] MDAT = box("mdat", new byte[5000]);

    private static byte[] movie(byte[] mvhd, byte[]... traks) {
        return box("moov", cat(mvhd, cat(traks)));
    }

    private static Mp4Audio.Info probe(byte[] file) throws IOException {
        return Mp4Audio.probe(Mp4Audio.of(file));
    }

    private static void assertRejected(String what, byte[] file) {
        try {
            probe(file);
            fail(what + "：應該丟出 IOException");
        } catch (IOException expected) {
            // 預期
        }
    }

    // ── 判斷編碼 ──

    @Test
    public void readsEac3FromAFastStartFile() throws IOException {
        // 使用者回報的檔案：avc1 + ec-3，28 分 13 秒
        byte[] file = cat(FTYP, movie(mvhd(1000, 1_693_000), trak("vide", "avc1"), trak("soun", "ec-3")), MDAT);
        Mp4Audio.Info info = probe(file);
        assertEquals("ec-3", info.audioCodec);
        assertTrue(info.hasVideo);
        assertEquals(1_693_000, info.durationMs);
        assertTrue(Mp4Audio.needsAacForTv(info.audioCodec));
    }

    @Test
    public void readsMoovAtTheEndOfTheFile() throws IOException {
        byte[] file = cat(FTYP, box("free", new byte[8]), MDAT,
                movie(mvhd(1000, 60_000), trak("vide", "avc1"), trak("soun", "mp4a")));
        Mp4Audio.Info info = probe(file);
        assertEquals("mp4a", info.audioCodec);
        assertTrue(info.hasVideo);
        assertFalse(Mp4Audio.needsAacForTv(info.audioCodec));
    }

    @Test
    public void readsAc3AndAudioOnlyFiles() throws IOException {
        Mp4Audio.Info info = probe(cat(FTYP, movie(mvhd(1000, 5000), trak("soun", "ac-3")), MDAT));
        assertEquals("ac-3", info.audioCodec);
        assertFalse(info.hasVideo);
        assertTrue(Mp4Audio.needsAacForTv(info.audioCodec));
    }

    @Test
    public void fileWithoutAudioHasEmptyCodec() throws IOException {
        Mp4Audio.Info info = probe(cat(FTYP, movie(mvhd(1000, 5000), trak("vide", "avc1")), MDAT));
        assertEquals("", info.audioCodec);
        assertTrue(info.hasVideo);
        assertFalse(Mp4Audio.needsAacForTv(info.audioCodec));
    }

    @Test
    public void usesTheFirstAudioTrackAndItsFirstSampleEntry() throws IOException {
        // ffmpeg 只轉第一條聲音軌（-map 0:a:0），判斷也以第一條為準
        Mp4Audio.Info info = probe(cat(FTYP, movie(mvhd(1000, 5000),
                trak("soun", "mp4a", "ec-3"), trak("vide", "avc1"), trak("soun", "ec-3")), MDAT));
        assertEquals("mp4a", info.audioCodec);
        assertTrue(info.hasVideo);

        info = probe(cat(FTYP, movie(mvhd(1000, 5000), trak("text", "tx3g"), trak("soun", "ec-3"),
                trak("soun", "mp4a")), MDAT));
        assertEquals("ec-3", info.audioCodec);
        assertFalse(info.hasVideo);
    }

    @Test
    public void onlyDolbyCodecsNeedConversion() {
        assertTrue(Mp4Audio.needsAacForTv("ec-3"));
        assertTrue(Mp4Audio.needsAacForTv("ac-3"));
        for (String codec : new String[]{"mp4a", "Opus", "fLaC", "alac", ".mp3", "", "EC-3", "ec-3 "}) {
            assertFalse(codec, Mp4Audio.needsAacForTv(codec));
        }
        assertFalse(Mp4Audio.needsAacForTv(null));
    }

    @Test
    public void labelsAreReadable() {
        assertEquals("E-AC-3（杜比數位 Plus）", Mp4Audio.label("ec-3"));
        assertEquals("AC-3（杜比數位）", Mp4Audio.label("ac-3"));
        assertEquals("AAC", Mp4Audio.label("mp4a"));
        assertEquals("Opus", Mp4Audio.label("Opus"));
        assertEquals("", Mp4Audio.label(""));
        assertEquals("", Mp4Audio.label(null));
    }

    // ── 片長 ──

    @Test
    public void durationUsesTheTimescale() throws IOException {
        assertEquals(1_693_021, probe(cat(FTYP, movie(mvhd(90_000, 152_371_890L), trak("soun", "mp4a")))).durationMs);
        assertEquals(1500, probe(cat(FTYP, movie(mvhd(600, 900), trak("soun", "mp4a")))).durationMs);
    }

    @Test
    public void readsVersion1Mvhd() throws IOException {
        // 64 位元片長：超過 32 位元也不溢位（時間單位 90000，約 100 小時）
        Mp4Audio.Info info = probe(cat(FTYP, movie(mvhd1(90_000, 32_400_000_000L), trak("soun", "mp4a"))));
        assertEquals(360_000_000L, info.durationMs);
    }

    @Test
    public void unknownDurationIsMinusOne() throws IOException {
        assertEquals(-1, probe(cat(FTYP, movie(mvhd(1000, 0xffffffffL), trak("soun", "mp4a")))).durationMs);
        assertEquals(-1, probe(cat(FTYP, movie(mvhd(1000, 0), trak("soun", "mp4a")))).durationMs);
        assertEquals(-1, probe(cat(FTYP, movie(mvhd(0, 5000), trak("soun", "mp4a")))).durationMs);
        assertEquals(-1, probe(cat(FTYP, movie(mvhd1(1000, -1L), trak("soun", "mp4a")))).durationMs);
        // 沒有 mvhd
        assertEquals(-1, probe(cat(FTYP, box("moov", trak("soun", "mp4a")))).durationMs);
    }

    // ── box 大小的特殊寫法 ──

    @Test
    public void handles64BitBoxSizes() throws IOException {
        byte[] file = cat(FTYP, box64("mdat", new byte[3000]),
                box64("moov", mvhd(1000, 7000), trak("vide", "avc1"), trak("soun", "ec-3")));
        Mp4Audio.Info info = probe(file);
        assertEquals("ec-3", info.audioCodec);
        assertEquals(7000, info.durationMs);
    }

    @Test
    public void sizeZeroMeansToTheEndOfTheFile() throws IOException {
        byte[] moov = movie(mvhd(1000, 7000), trak("soun", "ac-3"));
        byte[] open = moov.clone();
        System.arraycopy(u32(0), 0, open, 0, 4); // moov 的大小寫成 0
        assertEquals("ac-3", probe(cat(FTYP, open)).audioCodec);

        // mdat 延伸到檔尾、後面沒有 moov：不是能判斷的檔案
        byte[] mdat = MDAT.clone();
        System.arraycopy(u32(0), 0, mdat, 0, 4);
        assertRejected("mdat 到檔尾而沒有 moov", cat(FTYP, mdat));
    }

    // ── 壞檔與不是 MP4 的檔案 ──

    @Test
    public void rejectsFilesThatAreNotMp4() {
        assertRejected("空檔", new byte[0]);
        assertRejected("太短", new byte[]{0, 0, 0});
        assertRejected("全部是 0", new byte[4096]);
        assertRejected("文字檔", ascii("<!DOCTYPE html><html><head><title>404</title></head></html>"));
        // Matroska／WebM 的檔頭
        assertRejected("webm", cat(new byte[]{0x1a, 0x45, (byte) 0xdf, (byte) 0xa3, 1, 0, 0, 0, 0, 0, 0, 0x1f}, new byte[64]));
        assertRejected("只有 ftyp 與 mdat", cat(FTYP, MDAT));
    }

    @Test
    public void rejectsTruncatedFiles() {
        byte[] file = cat(FTYP, MDAT, movie(mvhd(1000, 60_000), trak("vide", "avc1"), trak("soun", "ec-3")));
        // 從各個位置截斷：要嘛丟 IOException、要嘛讀到完整結果，不能當掉或卡住
        for (int len = 0; len < file.length; len += 7) {
            byte[] cut = new byte[len];
            System.arraycopy(file, 0, cut, 0, len);
            try {
                probe(cut);
                fail("截斷到 " + len + " 位元組應該失敗");
            } catch (IOException expected) {
                // 預期
            }
        }
    }

    @Test
    public void rejectsImpossibleBoxSizes() {
        byte[] moov = movie(mvhd(1000, 60_000), trak("soun", "ec-3"));
        // 大小比檔頭還小
        for (int size = 2; size < 8; size++) {
            byte[] bad = moov.clone();
            System.arraycopy(u32(size), 0, bad, 0, 4);
            assertRejected("大小 " + size, cat(FTYP, bad));
        }
        // 大小超過檔案
        byte[] big = moov.clone();
        System.arraycopy(u32(moov.length + 1), 0, big, 0, 4);
        assertRejected("超過檔尾", cat(FTYP, big));
        // 64 位元大小為負數或極大
        assertRejected("64 位元大小過大", cat(FTYP, cat(u32(1), ascii("moov"), u64(Long.MAX_VALUE), new byte[64])));
        assertRejected("64 位元大小為負", cat(FTYP, cat(u32(1), ascii("moov"), u64(-1L), new byte[64])));
        assertRejected("64 位元大小比檔頭小", cat(FTYP, cat(u32(1), ascii("moov"), u64(8), new byte[64])));
    }

    @Test
    public void rejectsChildBoxesThatOverrunTheirParent() {
        // trak 裡的 mdia 宣稱比 trak 還大
        byte[] mdia = box("mdia", hdlr("soun"));
        byte[] bad = mdia.clone();
        System.arraycopy(u32(mdia.length + 500), 0, bad, 0, 4);
        assertRejected("子 box 超出上一層", cat(FTYP, box("moov", mvhd(1000, 5000), box("trak", bad)), MDAT));
    }

    @Test
    public void tooManyBoxesIsAnError() {
        // 大量 8 位元組的空 box：不能無止盡地走下去
        byte[] filler = new byte[8 * 30_000];
        for (int i = 0; i < filler.length; i += 8) {
            System.arraycopy(box("free"), 0, filler, i, 8);
        }
        assertRejected("box 過多", cat(FTYP, filler, movie(mvhd(1000, 5000), trak("soun", "ec-3"))));
    }

    @Test
    public void incompleteTracksAreSkippedNotFatal() throws IOException {
        // 聲音軌缺 stsd、hdlr 太短、stsd 沒有項目：當作沒有這條軌，其餘照常
        byte[] noStsd = box("trak", box("mdia", hdlr("soun"), box("minf", box("stbl", box("stts", new byte[8])))));
        byte[] shortHdlr = box("trak", box("mdia", box("hdlr", new byte[4])));
        byte[] emptyStsd = box("trak", box("mdia", hdlr("soun"),
                box("minf", box("stbl", box("stsd", u32(0), u32(0), new byte[8])))));
        byte[] noMdia = box("trak", box("tkhd", new byte[84]));
        Mp4Audio.Info info = probe(cat(FTYP, movie(mvhd(1000, 5000), noStsd, shortHdlr, emptyStsd, noMdia,
                trak("vide", "hvc1"), trak("soun", "ec-3"))));
        assertEquals("ec-3", info.audioCodec);
        assertTrue(info.hasVideo);
        assertEquals(5000, info.durationMs);
    }

    // ── 從真正的檔案讀（FileChannel） ──

    @Test
    public void readsFromAFileChannel() throws IOException {
        byte[] data = cat(FTYP, box("mdat", new byte[200_000]),
                movie(mvhd(1000, 1_693_000), trak("vide", "avc1"), trak("soun", "ec-3")));
        File file = File.createTempFile("mp4audio", ".mp4");
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(data);
            }
            try (FileInputStream in = new FileInputStream(file)) {
                Mp4Audio.Info info = Mp4Audio.probe(Mp4Audio.of(in.getChannel()));
                assertEquals("ec-3", info.audioCodec);
                assertTrue(info.hasVideo);
                assertEquals(1_693_000, info.durationMs);
            }
            // 截斷的檔案：丟例外而不是卡在讀取
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(data, 0, data.length - 40);
            }
            try (FileInputStream in = new FileInputStream(file)) {
                Mp4Audio.probe(Mp4Audio.of(in.getChannel()));
                fail("截斷的檔案應該失敗");
            } catch (IOException expected) {
                // 預期
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
