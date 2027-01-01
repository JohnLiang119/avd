## Why

使用者回報（2026-12-31 下載的「[卡羅說書] 28分鐘看懂許褚」，avc1 + ec-3）：投放到小米電視（Google Cast）只有畫面、沒有聲音；
其他 avc1 + mp4a 的檔案正常。

原因有兩層：

1. **下載時選到杜比音軌**。下載的格式條件是 `bestaudio[ext=m4a]`，沒有指定聲音編碼。
   YouTube 對部分影片同時提供 AAC 立體聲（140）與 E-AC-3／AC-3 5.1（328／380），副檔名都是 m4a；
   yt-dlp 排序時「聲道數」排在「編碼」之前，5.1 的杜比音軌因此勝過立體聲 AAC。
   以實際的 yt-dlp（2026.12.12）加上模擬的格式清單重現：舊條件選出 `137+328`（ec-3）。
2. **電視的 Cast 播放器不支援 E-AC-3／AC-3**，收到後照常播放畫面但沒有聲音，也不回報錯誤。

## What Changes

1. **下載優先選 AAC**（Windows 與 Android 共用同一條件）：
   - 聲音依序選：AAC 立體聲 → 任何 AAC → 其他 m4a（只有在完全沒有 AAC 時才會拿到杜比）。
   - 影像條件不變（先 avc1 的 mp4，再其他 mp4）。
2. **投放前檢查聲音編碼**（Android）：
   - 讀取 MP4 檔頭判斷第一條聲音軌的編碼；是 E-AC-3 或 AC-3 就先詢問。
   - 對話框說明原因，三個選擇：「轉換並投放」「直接投放（可能沒有聲音）」「取消」。
3. **在手機上轉成 AAC**（Android，使用 App 內建的 ffmpeg）：
   - 影像原樣複製，只把聲音轉成 AAC 立體聲 192 kbps；顯示進度。
   - 轉好、檢查無誤後取代原檔，同一部影片只需轉一次。
   - 無法覆寫原檔時（檔案不是這次安裝的 App 建立的），改用轉好的暫存檔投放，原檔不動。
   - 轉換失敗時說明原因；原檔完好時仍可直接投放。

## Non-goals

- 不做批次轉換，也不在下載清單標示聲音編碼：只在投放當下處理。
- 不處理 E-AC-3／AC-3 以外的編碼（DTS、AC-4 等不會從目前支援的來源下載到）。
- Windows 版沒有投放功能，不加轉檔；Windows 只改下載條件。
- 不保留 5.1 聲道：電視端 Cast 對多聲道 AAC 的支援不確定，一律轉為立體聲。

## Impact

- 前端：
  - 新增 `src/services/downloadFormat.ts`（格式條件）；`DownloadService.ts` 改用它。
  - `src/services/tvCast.ts` 新增檢查與轉換的封裝、提示文字；`App.vue` 的 `startCast` 在連線前先檢查。
- Android：
  - 新增 `DownloadFormat.java`、`Mp4Audio.java`（讀 MP4 檔頭）、`AacConvert.java`（ffmpeg 參數、進度、檢查）、
    `CastAudioConverter.java`（執行轉換與取代原檔）。
  - `YoutubeDlPlugin.java` 改用新的格式條件；`TvCastPlugin.java` 新增 `probeAudio`、`convertAudio`、`cancelConvert`。
- 測試：
  - vitest：格式條件（含與 Java 常數一致）、提示與進度文字。
  - JUnit：`Mp4AudioTest`、`AacConvertTest`、`DownloadFormatTest`。
  - 本機另以實際的 yt-dlp 驗證格式條件在各種格式清單下的選擇。
- 風險：
  - ffmpeg 在手機上的實際執行、取代原檔、電視播放轉好的檔案，都需要實機確認。
  - 轉換期間需要與影片同樣大小的可用空間（原檔無法直接讀取時為兩倍）。
