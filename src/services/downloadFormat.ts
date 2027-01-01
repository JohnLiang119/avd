/**
 * 下載影片時交給 yt-dlp 的格式條件（OpenSpec cast-audio-aac D1）。Windows 與 Android 共用同一條件，
 * Android 的那一份在 `DownloadFormat.java`，測試會確認兩邊相同。
 *
 * 聲音依序選 AAC 立體聲、任何 AAC、其他 m4a。不能只寫 `bestaudio[ext=m4a]`：YouTube 的 E-AC-3／AC-3 5.1
 * 音軌副檔名也是 m4a，而 yt-dlp 先比聲道數才比編碼，5.1 的杜比音軌會勝過立體聲 AAC；
 * 電視的 Cast 播放器不支援杜比，投放後只有畫面沒有聲音。
 */

/** 影像：先 H.264 的 mp4（iPad／iPhone 與電視相容性最高），再其他 mp4。 */
const VIDEO_CHOICES = [
  'bestvideo[ext=mp4][vcodec^=avc1]',
  'bestvideo[ext=mp4]',
];

/** 聲音：AAC 立體聲 → 任何 AAC → 其他 m4a（來源完全沒有 AAC 時的最後手段）。 */
const AUDIO_CHOICES = [
  'bestaudio[ext=m4a][acodec^=mp4a][audio_channels<=2]',
  'bestaudio[ext=m4a][acodec^=mp4a]',
  'bestaudio[ext=m4a]',
];

/** 聲音的相容性優先於影像編碼：先換影像、再放寬聲音。最後才是已合併的檔案。 */
export const VIDEO_FORMAT_SELECTOR = [
  ...AUDIO_CHOICES.flatMap(audio => VIDEO_CHOICES.map(video => `${video}+${audio}`)),
  'best[ext=mp4]',
  'best',
].join('/');
