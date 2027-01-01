package com.mattpocock.avd;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 把影片的聲音轉成 AAC 的純邏輯（OpenSpec cast-audio-aac D3）：ffmpeg 參數、進度、結果檢查。
 * 實際執行在 {@link CastAudioConverter}。
 */
final class AacConvert {

    private AacConvert() {
    }

    /** 轉出的 AAC 位元率。 */
    static final int AUDIO_BITRATE_KBPS = 192;
    /** 除了檔案本身以外要多留的可用空間。 */
    static final long SPACE_MARGIN_BYTES = 50L * 1024 * 1024;
    /** 轉換前後片長可以相差多少（聲音編碼的前置取樣會造成些微差異）。 */
    static final long DURATION_TOLERANCE_MS = 2000;

    /**
     * ffmpeg 指令：影像原樣複製，第一條聲音軌轉成 AAC 立體聲。
     * 立體聲：電視的 Cast 播放器對多聲道 AAC 的支援不確定。faststart：與 yt-dlp 合併的檔案相同，電視可以更快開始播放。
     */
    static List<String> ffmpegArgs(String ffmpeg, String input, String output) {
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpeg);
        // 只印錯誤；進度以「鍵=值」的形式輸出到標準輸出
        cmd.addAll(Arrays.asList("-hide_banner", "-nostdin", "-loglevel", "error", "-nostats", "-progress", "pipe:1", "-y"));
        cmd.addAll(Arrays.asList("-i", input));
        // 影像（含封面圖）全部照搬；沒有影像軌也不算錯。聲音只取第一條
        cmd.addAll(Arrays.asList("-map", "0:v?", "-map", "0:a:0"));
        cmd.addAll(Arrays.asList("-c:v", "copy"));
        cmd.addAll(Arrays.asList("-c:a", "aac", "-b:a", AUDIO_BITRATE_KBPS + "k", "-ac", "2"));
        cmd.addAll(Arrays.asList("-map_metadata", "0", "-movflags", "+faststart"));
        cmd.addAll(Arrays.asList("-f", "mp4", output));
        return cmd;
    }

    /** ffmpeg 相依函式庫的搜尋路徑，與 youtubedl-android 呼叫 ffmpeg 時相同。packagesDir 是它解開套件的資料夾。 */
    static String libraryPath(String packagesDir) {
        return packagesDir + "/python/usr/lib:" + packagesDir + "/ffmpeg/usr/lib:" + packagesDir + "/aria2c/usr/lib";
    }

    /** 這一行是不是 `-progress` 輸出的「鍵=值」（不是的話就是錯誤訊息）。 */
    static boolean isProgressLine(String line) {
        if (line == null) return false;
        int eq = line.indexOf('=');
        if (eq <= 0) return false;
        String key = line.substring(0, eq);
        switch (key) {
            case "frame":
            case "fps":
            case "bitrate":
            case "total_size":
            case "out_time_us":
            case "out_time_ms":
            case "out_time":
            case "dup_frames":
            case "drop_frames":
            case "speed":
            case "progress":
                return true;
            default:
                return key.startsWith("stream_");
        }
    }

    /**
     * 進度行裡「已處理到影片的哪裡」（毫秒）；不是這種行、或還沒有數值時回 -1。
     * out_time_us 與 out_time_ms 的單位都是微秒（後者是 ffmpeg 的歷史包袱）。
     */
    static long progressTimeMs(String line) {
        if (line == null) return -1;
        String value;
        if (line.startsWith("out_time_us=")) {
            value = line.substring("out_time_us=".length());
        } else if (line.startsWith("out_time_ms=")) {
            value = line.substring("out_time_ms=".length());
        } else {
            return -1;
        }
        try {
            long us = Long.parseLong(value.trim());
            return us < 0 ? -1 : us / 1000;
        } catch (NumberFormatException e) {
            return -1; // 剛開始時是 N/A
        }
    }

    /** 轉換進度 0–99（100 留給整個流程完成）；片長不明回 -1。 */
    static int percent(long doneMs, long durationMs) {
        if (durationMs <= 0 || doneMs < 0) return -1;
        long p = doneMs * 100 / durationMs;
        return (int) Math.max(0, Math.min(99, p));
    }

    /** 轉出的檔案哪裡不對；沒問題回 null。有問題就不可以取代原檔。 */
    static String outputProblem(Mp4Audio.Info before, Mp4Audio.Info after) {
        if (after == null) return "讀不到轉出的檔案";
        if (!"mp4a".equals(after.audioCodec)) {
            return after.audioCodec.isEmpty() ? "轉出的檔案沒有聲音" : "轉出的聲音不是 AAC（" + after.audioCodec + "）";
        }
        if (before.hasVideo && !after.hasVideo) return "轉出的檔案沒有影像";
        if (before.durationMs > 0) {
            if (after.durationMs <= 0) return "轉出的檔案片長不明";
            long diff = Math.abs(after.durationMs - before.durationMs);
            if (diff > DURATION_TOLERANCE_MS) {
                return "片長不符（原本 " + before.durationMs / 1000 + " 秒，轉出 " + after.durationMs / 1000 + " 秒）";
            }
        }
        return null;
    }

    /** 轉換需要的可用空間：轉出的檔案與原檔差不多大；原檔無法直接讀取、要先複製一份時再加一份。 */
    static long requiredFreeBytes(long inputSize, boolean copyInput) {
        long size = Math.max(0, inputSize);
        return size * (copyInput ? 2 : 1) + SPACE_MARGIN_BYTES;
    }

    /** 快取檔名用的鍵：原檔換了內容（大小或修改時間不同）就是另一個鍵。 */
    static String cacheKey(String uri, long size, long modifiedSeconds) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-1");
            byte[] digest = sha.digest((uri + "|" + size + "|" + modifiedSeconds).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 10; i++) hex.append(String.format("%02x", digest[i]));
            return hex.toString();
        } catch (Exception e) {
            return Long.toHexString((uri + "|" + size + "|" + modifiedSeconds).hashCode() & 0xffffffffL);
        }
    }
}
