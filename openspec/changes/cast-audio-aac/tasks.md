# 任務

## 1. 規格
- [x] 1.1 找出原因（以實際 yt-dlp 重現選到 ec-3）；確認內建 ffmpeg 可轉檔；撰寫 proposal、design、spec。

## 2. 程式
- [x] 2.1 格式條件：`downloadFormat.ts`、`DownloadFormat.java`，`DownloadService.ts` 與 `YoutubeDlPlugin.java` 改用；vitest 與 JUnit。
- [x] 2.2 `Mp4Audio`（讀 MP4 檔頭）與 `Mp4AudioTest`。
- [x] 2.3 `AacConvert`（參數、進度、檢查）與 `AacConvertTest`；`CastAudioConverter`（執行 ffmpeg、取代原檔、快取、中斷後續寫）。
- [x] 2.4 `TvCastPlugin`：`probeAudio`、`convertAudio`、`cancelConvert`、進度事件。
- [x] 2.5 前端：`tvCast.ts` 封裝與文字（vitest）、`App.vue` 的 `startCast` 流程。

## 3. 驗證與發布
- [x] 3.1 本機：JUnit（純邏輯）、`npm test`、`vue-tsc`、`npm run build`、yt-dlp 格式選擇。
  - JUnit 28 個通過（`Mp4AudioTest` 19、`AacConvertTest` 7、`DownloadFormatTest` 2）；`CastAudioConverter` 以 android-all 與 ffmpeg 函式庫的 jar 編譯通過。
  - `npm test` 653 個通過（新增 21 個）；`vue-tsc` 無錯誤；`npm run build` 成功。
  - yt-dlp 2026.12.12 對模擬格式清單：有 ec-3／ac-3 時由 `137+328` 改選 `137+140`；其餘情況見 design.md D1。
  - 實際 ffmpeg 轉換 ec-3／ac-3 測試檔：結果為 avc1 + AAC 立體聲 192 kbps，片長相同，`moov` 在檔頭，進度 1%→99%。
  - 對話框三個畫面在瀏覽器顯示正常。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
  - 開發分支編譯（run 53104001517）：APK、MSI 成功，`:app:testDebugUnitTest` 通過。
  - PR #50 合併（faf8675），main 的發布流程（run 53104427891）成功。
  - Release v1.0.202 含 AVD APK、MSI、PrimeKey、TVReceiver 四個檔案。
  - 發布的 APK：dex 內有 `Mp4Audio`、`AacConvert`、`CastAudioConverter`、`DownloadFormat` 與新的格式條件（舊條件只剩作為新條件的結尾）；
    前端資源內有對話框文字；`libffmpeg.so` 與 `libffmpeg.zip.so` 仍在。
- [ ] 3.3 實機（使用者）：新下載為 mp4a；舊的 ec-3 檔投放時出現提示，轉換後電視有聲音、原檔已取代。
