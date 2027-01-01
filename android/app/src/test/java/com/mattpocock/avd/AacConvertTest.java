package com.mattpocock.avd;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class AacConvertTest {

    @Test
    public void ffmpegCopiesVideoAndEncodesStereoAac() {
        List<String> cmd = AacConvert.ffmpegArgs("/lib/libffmpeg.so", "/in/許褚: 上.mp4", "/work/out.mp4");
        assertEquals("/lib/libffmpeg.so", cmd.get(0));
        assertEquals("/work/out.mp4", cmd.get(cmd.size() - 1));
        String joined = String.join(" ", cmd);
        assertTrue(joined.contains("-i /in/許褚: 上.mp4 "));
        assertTrue(joined.contains("-c:v copy"));
        assertTrue(joined.contains("-c:a aac -b:a 192k -ac 2"));
        assertTrue(joined.contains("-map 0:v? -map 0:a:0"));
        assertTrue(joined.contains("-movflags +faststart"));
        assertTrue(joined.contains("-progress pipe:1"));
        assertTrue(joined.contains("-nostdin")); // 不等鍵盤輸入
        assertTrue(joined.contains("-y")); // 覆蓋上次留下的暫存檔
        // 檔名原樣是一個參數（不經 shell）
        assertEquals("/in/許褚: 上.mp4", cmd.get(cmd.indexOf("-i") + 1));
        // 全域選項都在輸入之前
        assertTrue(cmd.indexOf("-progress") < cmd.indexOf("-i"));
    }

    @Test
    public void libraryPathMatchesYoutubedlAndroid() {
        assertEquals("/p/python/usr/lib:/p/ffmpeg/usr/lib:/p/aria2c/usr/lib", AacConvert.libraryPath("/p"));
    }

    @Test
    public void progressLinesAreRecognised() {
        assertEquals(12345, AacConvert.progressTimeMs("out_time_us=12345678"));
        assertEquals(12345, AacConvert.progressTimeMs("out_time_ms=12345678")); // 名稱是 ms，單位其實是微秒
        assertEquals(0, AacConvert.progressTimeMs("out_time_us=0"));
        assertEquals(-1, AacConvert.progressTimeMs("out_time_us=N/A"));
        assertEquals(-1, AacConvert.progressTimeMs("out_time_us=-9223372036854775808"));
        assertEquals(-1, AacConvert.progressTimeMs("out_time=00:00:12.345678"));
        assertEquals(-1, AacConvert.progressTimeMs("progress=continue"));
        assertEquals(-1, AacConvert.progressTimeMs(null));

        for (String line : new String[]{"frame=120", "fps=30.0", "stream_0_0_q=-1.0", "bitrate= 192.0kbits/s",
                "total_size=1024", "out_time_us=1", "out_time_ms=1", "out_time=00:00:01.000000", "dup_frames=0",
                "drop_frames=0", "speed=45.2x", "progress=end"}) {
            assertTrue(line, AacConvert.isProgressLine(line));
        }
        // 錯誤訊息不能被當成進度而吞掉
        assertFalse(AacConvert.isProgressLine("[eac3 @ 0x7f] frame sync error"));
        assertFalse(AacConvert.isProgressLine("/in/a=b.mp4: No such file or directory"));
        assertFalse(AacConvert.isProgressLine("Error opening input file"));
        assertFalse(AacConvert.isProgressLine(""));
        assertFalse(AacConvert.isProgressLine(null));
    }

    @Test
    public void percentIsClampedAndUnknownWithoutDuration() {
        long duration = 28 * 60_000L;
        assertEquals(0, AacConvert.percent(0, duration));
        assertEquals(50, AacConvert.percent(14 * 60_000L, duration));
        assertEquals(99, AacConvert.percent(duration, duration)); // 100 留給整個流程完成
        assertEquals(99, AacConvert.percent(duration * 2, duration));
        assertEquals(-1, AacConvert.percent(1000, -1));
        assertEquals(-1, AacConvert.percent(1000, 0));
        assertEquals(-1, AacConvert.percent(-1, duration));
    }

    private static Mp4Audio.Info info(String codec, boolean video, long durationMs) {
        return new Mp4Audio.Info(codec, video, durationMs);
    }

    @Test
    public void outputMustBeAacWithSameVideoAndLength() {
        Mp4Audio.Info before = info("ec-3", true, 1_693_000);
        assertNull(AacConvert.outputProblem(before, info("mp4a", true, 1_693_021)));
        assertNull(AacConvert.outputProblem(before, info("mp4a", true, 1_691_000))); // 差 2 秒以內
        assertNotNull(AacConvert.outputProblem(before, null));
        assertNotNull(AacConvert.outputProblem(before, info("ec-3", true, 1_693_000))); // 聲音沒轉
        assertNotNull(AacConvert.outputProblem(before, info("", true, 1_693_000))); // 聲音不見了
        assertNotNull(AacConvert.outputProblem(before, info("mp4a", false, 1_693_000))); // 影像不見了
        assertNotNull(AacConvert.outputProblem(before, info("mp4a", true, 900_000))); // 轉到一半
        assertNotNull(AacConvert.outputProblem(before, info("mp4a", true, -1))); // 片長讀不到
        // 原檔本來就沒有影像、片長不明：不比這兩項
        assertNull(AacConvert.outputProblem(info("ac-3", false, -1), info("mp4a", false, 5000)));
    }

    @Test
    public void spaceNeededDependsOnWhetherInputIsCopied() {
        long mb = 1024 * 1024;
        assertEquals(500 * mb + AacConvert.SPACE_MARGIN_BYTES, AacConvert.requiredFreeBytes(500 * mb, false));
        assertEquals(1000 * mb + AacConvert.SPACE_MARGIN_BYTES, AacConvert.requiredFreeBytes(500 * mb, true));
        assertEquals(AacConvert.SPACE_MARGIN_BYTES, AacConvert.requiredFreeBytes(-1, true));
        // 4 GB 以上不溢位
        assertTrue(AacConvert.requiredFreeBytes(6000 * mb, true) > 12000 * mb);
    }

    @Test
    public void cacheKeyChangesWithTheFile() {
        String key = AacConvert.cacheKey("content://media/external/video/media/42", 1000, 1_800_000_000L);
        assertEquals(20, key.length());
        assertTrue(key.matches("[0-9a-f]+"));
        assertEquals(key, AacConvert.cacheKey("content://media/external/video/media/42", 1000, 1_800_000_000L));
        assertNotEquals(key, AacConvert.cacheKey("content://media/external/video/media/43", 1000, 1_800_000_000L));
        assertNotEquals(key, AacConvert.cacheKey("content://media/external/video/media/42", 1001, 1_800_000_000L));
        assertNotEquals(key, AacConvert.cacheKey("content://media/external/video/media/42", 1000, 1_800_000_001L));
    }
}
