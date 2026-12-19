## Why

使用者沒有獨立路由器，小米電視（MiTV-MSSP3，Android TV 9，32 位元）經手機熱點上網。
手機的系統「投屏」（Miracast）會強制關閉熱點，所以 v1.0.165 的即時鏡頭（Presentation）在這個環境用不了。
F8 實測：經熱點以 Chromecast 預設接收器播放 HLS 直播，延遲 5–8 秒且會轉圈，不適合即時鏡頭。
F8 實測電視：硬體 H.264 解碼器 OMX.MS.AVC.Decoder（1080p30 足夠，只能開一個實例），手機→電視 TCP 8765 埠可通，約 114 Mbit/s。

## What Changes

- 新增獨立的小 App「AVD 鏡頭接收」（`android/tvreceiver`，純 Java、沒有原生函式庫，32 位元電視可裝）：
  - 背景以前景服務監聽 TCP 8765 埠；開機自動啟動（若電視允許），也可從電視的應用程式清單開啟。
  - 手機一連上，電視自動跳到全螢幕，以硬體解碼即時顯示鏡頭畫面；只顯示畫面，錄影中右上角小紅點。
  - 手機結束或斷線時，電視回到原本的畫面。直接開啟時顯示等待畫面與電視位址。
- 手機「即時鏡頭」新增「經熱點投到電視」：
  - 自動尋找接收端：先試上次投放影片用的電視，再掃描熱點同網段，連上後狀態列顯示「電視：<名稱> 1920×1080（熱點）」。
  - CameraX 預覽畫面送進 MediaCodec 硬體編碼（H.264 Baseline、每秒一個關鍵影格），以自訂的簡單封包經 TCP 送到電視；
    網路塞住時丟掉舊影格並要求新的關鍵影格，不累積延遲。
  - 方向與前鏡頭鏡像由電視依手機回報的角度轉正；橫拿填滿、直拿留黑邊（與 v1.0.165 相同的規則）。
  - 錄影、切換鏡頭、常亮、權限與「電視中斷錄影繼續」沿用 v1.0.165；投屏（Presentation）仍可用，兩者都在時優先用投屏。
- Release 多一個 `TVReceiver_<版號>.apk`；為避免手機的「檢查更新」誤下載接收端，更新檢查改為只挑 `AVD_` 開頭的 APK，
  且接收端在 Release 建立後才上傳（排在 AVD 安裝檔之後，舊版 App 的更新檢查也不會選到它）。

## Non-goals

- 不傳送聲音到電視（避免嘯叫；錄影照常收音）。
- 不支援多台電視同時接收、不支援電視端遙控手機。
- 不做加密或配對：只在使用者自己的熱點區網內使用，接收端只接受帶正確開頭標記的連線。
- 不保證小米電視允許開機自動啟動；不允許時需手動開啟一次接收端。

## Impact

- 新增：`android/tvreceiver/`（模組）、`android/camstream/`（手機與電視共用的封包格式與畫面轉正計算，純 Java）、
  `HotspotCameraLink.java`（手機端連線與編碼）、JUnit、`src/services/updateAsset.ts` 與 vitest。
- 修改：`LiveCameraActivity`、`LiveCameraPlugin`（傳入上次投放的電視位址）、`android/settings.gradle`、`app/build.gradle`、
  `src/App.vue`、`src/services/liveCamera.ts`、`src/services/UpdateService.ts`、`.github/workflows/release.yml`。
