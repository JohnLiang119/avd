## Why

使用者的「F8」是**手機**（先前 cast-to-tv 提案亦同），要在手機上錄製螢幕並得到 **MP4**。
先前的 `screen-record-f8` 誤把 F8 當成電腦鍵盤的 F8 鍵，做成 Windows 版熱鍵錄影；本提案改為 Android 手機版。
Android 內建 MediaProjection 與 MediaRecorder，可直接輸出 H.264 MP4，不需 ffmpeg 轉檔。

## What Changes

- Android 版新增**螢幕錄影**：主畫面控制列的「錄影」鈕（與「連線車機」同一欄）按下後，系統顯示「開始錄製或投放內容」的授權視窗，同意後開始錄製。
- 錄製期間以前景服務（型別 `mediaProjection`）運作，使用者可離開 AVD 去錄別的 App；通知列顯示計時與「停止」鈕，回到 AVD 也能按「■ mm:ss」停止。
- 輸出 H.264 MP4（30 fps），存到手機的 **Movies/AVD**，相簿與檔案管理員可直接看到；檔名 `AVD錄影_yyyyMMdd_HHmmss.mp4`。
- 解析度依螢幕實際大小，長邊超過 1920 時等比縮小，寬高取偶數；位元率隨解析度調整。
- **時間控制參數（偏好設定 › 螢幕錄影）**：
  - **時長上限**：自行輸入分鐘數（0 或留空＝不限，預設；最多 720 分鐘），時間到自動停止並存檔，Toast 註明「已達時長上限，自動停止」。
  - **開始倒數**：自行輸入秒數（0 或留空＝立即開始，預設；最多 30 秒）。系統授權後先倒數再開錄，通知列與按鈕顯示倒數，可隨時取消。
- **錄製聲音（偏好設定 › 螢幕錄影）**：開關，預設關閉。開啟後同時錄**麥克風**（單聲道 AAC 128 kbps），影片內含音軌；
  第一次錄影時請求麥克風權限，被拒時這次只錄畫面並提示；通知列註明「含麥克風聲音」。
- 停止後以 Toast 顯示存檔位置；錄製中被系統終止（使用者從狀態列停止分享、被別的 App 接管）時，已錄的部分照樣存成可播放的檔案。

## Non-goals

- **不錄手機內部播放的聲音**（系統音訊）。`MediaRecorder` 無法擷取內部音訊，需改用 AudioPlaybackCapture 並自行編碼合流，列為後續提案；也不同時錄麥克風與內部音訊。
- 錄製中旋轉螢幕不會改變影片方向（影片維持開始時的方向）。
- 不提供快速設定磚、暫停／繼續、畫質設定。
- Windows 版 F8 錄影（`screen-record-f8`，v1.0.149）維持原狀，不在本提案範圍。

## Impact

- 原生：`ScreenRecordProfile`（純函式）、`ScreenRecordManager`、`ScreenRecordService`、`ScreenRecordPlugin`，`MainActivity` 註冊，`AndroidManifest.xml` 新增服務與 `FOREGROUND_SERVICE_MEDIA_PROJECTION` 權限。
- 前端：`src/services/screenRecordAndroid.ts`、`src/composables/useAndroidScreenRecord.ts`、`src/App.vue`。
- 修改原生程式，發布前須以 `release.yml`（`workflow_dispatch`）確認 APK 與 MSI 皆可編譯。
