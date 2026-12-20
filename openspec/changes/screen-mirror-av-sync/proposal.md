## Why

v1.0.172 實測（電視 MiTV-MSSP3，約 7 分鐘 log）：
- 聲音正常：OMX.google.aac.decoder 48 kHz 立體聲，約 47 封包／秒，只丟過 3 次。
- 影像問題：手機螢幕 120 Hz，常送出約 120 fps。電視 OMX.MS.AVC.Decoder 只跟得上約 78～88 fps，
  每秒丟約 42 格，「解碼跟不上，丟掉 15 格」共 87 次。影像時快時慢、跳格，與連續的聲音對不上。
- 沒有影音時間差的記錄，量不出同步誤差。
- 手機媒體音量調到 0，電視仍有聲音（擷取的是 App 的原始聲音），使用者希望投放時手機能靜音。
- 電視接收端看不到版號，安裝後難以確認版本。

## What Changes

1. 影像幀率上限：1080p 以下 60 fps、4K 30 fps；在手機編碼前就丟（`max-fps-to-encoder`），不送到電視再丟。
2. 影音共用時間基準：
   - 手機端影像與聲音的時間戳都取自同一個單調時鐘（System.nanoTime）。
   - 電視端以聲音為主時鐘：影像比聲音早超過 40 ms 就等，晚超過 100 ms 就丟，只丟過期的格。
3. 電視端 log：
   - 每秒一行「同步 影像-聲音=±xx ms 影像佇列=n 聲音緩衝=n ms」。
   - 丟格記錄原因（「丟格 過期」「丟格 佇列滿」）。
4. 「投螢幕時手機靜音」開關（預設開，註明耳機也會安靜）：
   - 投放有聲時把手機媒體音量設為 0，結束時還原。
   - 使用者自己調過音量就不蓋回。App 被強制關閉時，下次啟動還原。
5. 電視等待畫面顯示「v<版號>（版本碼 n）」；服務啟動時印一行版本 log。

## Non-goals

- 不改畫質與位元率。
- 不做逐格的精細同步：允許 ±40 ms 內直接顯示。

## Impact

- `android/app`：
  - `HotspotCameraLink` 編碼器幀率上限。
  - `ScreenAudioCapture` 時間戳改用 AudioRecord 的單調時鐘時間。
  - `ScreenMirrorService` 手機靜音與還原。
  - `ScreenMirrorPlugin` 新增 `setMutePhone`，並在 App 啟動時還原音量。
- `android/tvreceiver`：
  - `AudioPlayer` 提供聲音時鐘與緩衝量。
  - `ReceiverSession` 依聲音時鐘顯示或丟格，並輸出同步 log。
  - `ReceiverActivity` 顯示版號；`ReceiverService` 印版本 log。
- 前端：`screenMirror.ts` 的靜音偏好與狀態文字（vitest），以及 `App.vue` 的開關。
