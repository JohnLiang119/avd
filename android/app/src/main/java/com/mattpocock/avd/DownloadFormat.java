package com.mattpocock.avd;

/**
 * 下載影片時交給 yt-dlp 的格式條件（OpenSpec cast-audio-aac D1）。
 * 與前端 `src/services/downloadFormat.ts` 的 VIDEO_FORMAT_SELECTOR 必須相同（vitest 會比對這個檔案）。
 *
 * 聲音依序選 AAC 立體聲、任何 AAC、其他 m4a。不能只寫 bestaudio[ext=m4a]：YouTube 的 E-AC-3／AC-3 5.1
 * 音軌副檔名也是 m4a，而 yt-dlp 先比聲道數才比編碼，5.1 的杜比音軌會勝過立體聲 AAC；
 * 電視的 Cast 播放器不支援杜比，投放後只有畫面沒有聲音。
 */
final class DownloadFormat {

    private DownloadFormat() {
    }

    static final String VIDEO = "bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a][acodec^=mp4a][audio_channels<=2]/bestvideo[ext=mp4]+bestaudio[ext=m4a][acodec^=mp4a][audio_channels<=2]/bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a][acodec^=mp4a]/bestvideo[ext=mp4]+bestaudio[ext=m4a][acodec^=mp4a]/bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a]/bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best";
}
