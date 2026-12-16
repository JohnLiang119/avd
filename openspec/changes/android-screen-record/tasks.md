## 1. 原生端（Java）

- [x] 1.1 `ScreenRecordProfile`：輸出尺寸（偶數、長邊 ≤1920）、位元率、檔名（純函式）與 JUnit。
- [x] 1.2 `ScreenRecordManager`：狀態單例與監聽。
- [x] 1.3 `ScreenRecordService`：前景服務（mediaProjection）、MediaProjection、VirtualDisplay、MediaRecorder、MediaStore 存檔、通知與「停止」。
- [x] 1.4 `ScreenRecordPlugin`：start（含通知權限與系統授權視窗）／stop／getStatus 與 `recordStatus` 事件；`MainActivity` 註冊。
- [x] 1.5 `AndroidManifest.xml`：`FOREGROUND_SERVICE_MEDIA_PROJECTION` 權限與服務宣告。

## 2. 前端

- [x] 2.1 `src/services/screenRecordAndroid.ts` 與 vitest。
- [x] 2.2 `src/composables/useAndroidScreenRecord.ts`。
- [x] 2.3 `src/App.vue`：第二排最左（取代空白佔位）新增錄影鈕。

## 2b. 時間控制參數（時長上限、開始倒數）

- [x] 2b.1 `ScreenRecordProfile`：`clampMaxDurationSec`、`clampDelaySec` 與 JUnit。
- [x] 2b.2 `ScreenRecordManager`／`ScreenRecordService`／`ScreenRecordPlugin`：倒數狀態、倒數內取消、時長上限自動停止、`autoStopped`。
- [x] 2b.3 前端：輸入欄與純函式（自由輸入，不再是固定選項）（`sanitize*`、`buildStartOptions`、倒數按鈕文字）、偏好設定「螢幕錄影」區塊、vitest。
- [x] 2b.4 驗證、進版（v1.0.151）、雲端編譯、合併。

- [x] 2b.5 設定改為自由輸入分鐘數／秒數（v1.0.152）：驗證、進版、雲端編譯、合併。

## 2c. 錄製麥克風聲音

- [x] 2c.1 原生端：`RECORD_AUDIO`／`FOREGROUND_SERVICE_MICROPHONE`、服務型別 `mediaProjection|microphone`、MediaRecorder 音訊來源與 AAC、權限請求與 `audio` 回報、通知註記。
- [x] 2c.2 前端：「錄製聲音」開關、`buildStartOptions` 帶 `audio`、被拒提示 `audioFallbackNotice` 與 vitest。
- [x] 2c.3 驗證、進版（v1.0.153）、雲端編譯、合併。

## 2d. 錄製網頁影片（背景虛擬螢幕）

- [x] 2d.1 原生端：`WebRecordService`（VirtualDisplay + Presentation + WebView、先錄後播、結束／逾時／停止、通知）、`WebRecordScript`、`RecordOutput`（與螢幕錄影共用）、`ScreenRecordPlugin.recordWeb`、`ScreenRecordManager` 多監聽者與「準備中」、Manifest 宣告；移除全螢幕的 `WebRecordActivity`。
- [x] 2d.2 純函式與 JUnit：`isHttpUrl`、`webMaxDurationSec`；腳本以瀏覽器模擬驗證（找到影片、廣告→正片不誤停、真的播完才回報）。
- [x] 2d.3 前端：`extractWebUrl`、`buildWebRecordOptions`、`recordWeb`、「準備中」按鈕狀態、網址列「●」鈕、`ACTION_GLYPH.record` 與 vitest。
- [x] 2d.4 驗證、進版（v1.0.155）、雲端編譯、合併；**實機驗證虛擬螢幕與 Presentation（待使用者回報）**。

## 2e. 自動點播放鈕

- [x] 2e.1 `WebRecordScript`：白名單比對自動點「試看／播放」、`__avdPlay` 已在播放時立即回報 `playing`；以瀏覽器模擬驗證只點試看、不點付費／會員／下載按鈕。
- [x] 2e.2 驗證、進版（v1.0.156）、雲端編譯、合併；實機以優酷手機版驗證（待使用者回報）。

## 2f. 即時預覽

- [x] 2f.1 原生端：`ScreenRecordManager` 階段文字／預覽事件／預覽開關、`WebRecordService` 每秒 PixelCopy 縮圖（退回 WebView.draw）、`ScreenRecordPlugin.setPreview` 與 `recordPreview` 事件。
- [x] 2f.2 前端：預覽區與階段文字（`isPreviewVisible`、`describePreviewStage`、`sanitizePreviewImage`）、可見性開關與 vitest。
- [x] 2f.3 驗證、進版（v1.0.157）、雲端編譯、合併；實機確認預覽畫面是否含影片（待使用者回報）。

## 3. 驗證與發布

- [x] 3.1 `npm test`、`npx vue-tsc --noEmit`、`npm run build`。
- [x] 3.2 以開發分支手動觸發 `release.yml`（只編譯）確認 APK 與 MSI。
- [ ] 3.3 進版、PR、合併、確認 Release 含 APK 與 MSI。

## 2g. 預覽圖可點與自動點擊修正

- [x] 2g.1 腳本：`started` 旗標、放寬比對、`tapAt` 事件；原生端 `dispatchTap`／`tapPreview`、播放逾時 120 秒。
- [x] 2g.2 前端：`previewTapPosition`、預覽圖點擊轉送、提示文字與 vitest。
- [ ] 2g.3 驗證、進版（v1.0.158）、雲端編譯、合併；實機確認點預覽圖能點到按鈕（待使用者回報）。

## 2h. 已錄影片清單

- [x] 2h.1 原生端：`RecordingLibrary`（清單、播放、刪除）與外掛方法 `listRecordings`／`playRecording`／`deleteRecording`。
- [x] 2h.2 前端：「錄影檔」鈕與清單彈窗、`normalizeRecordings`／`formatFileSize`／`describeRecordingItem` 與 vitest。
- [ ] 2h.3 驗證、進版（v1.0.159）、雲端編譯、合併；實機確認清單、播放、刪除（待使用者回報）。

- [x] 2h.4 修正：播放後藏掉蓋在影片上的封面層（D14），瀏覽器模擬驗證。

## 2i. 內部音訊與錄製時靜音

- [x] 2i.1 原生端：`InternalAudio`（擷取＋AAC＋靜音）、`Mp4Mux`（合併）、`RecordOutput` 暫存模式、兩個服務與外掛的 `audioMode`／`mute`、清單與 `allowAudioPlaybackCapture`。
- [x] 2i.2 前端：聲音來源選單、「錄製時手機靜音」開關、`normalizeAudioMode`／`effectiveMute` 與 vitest。
- [ ] 2i.3 驗證、進版（v1.0.160）、雲端編譯、合併；實機確認有聲音、靜音時檔案仍有聲音（待使用者回報）。
- [x] 2i.4 順帶：設定面板新增「開啟 App 時檢查更新」與「有新版直接更新」兩個開關（啟動檢查移到設定讀回後才執行）。
- [x] 2i.5 授權視窗固定為整個螢幕（D16，Android 14+）；進版 v1.0.161。

- [x] 2i.6 錄製時靜音改為鎖住音量（D17）；錄影檔清單新增批次刪除（選取、全選、刪除所選）。

- [x] 2i.7 靜音鎖定改為可選（預設不干涉）；網頁影片起始秒數（續錄）：`parseStartSeconds`、腳本 `seekStart`、原生 `startAtSec`、存檔後清空；進版 v1.0.162（含批次刪除）。

- [x] 2i.8 已錄影片投影到電視（D19）；進版 v1.0.164。
