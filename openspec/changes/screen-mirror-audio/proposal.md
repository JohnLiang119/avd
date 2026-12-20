## Why

v1.0.170 的「投螢幕」只送畫面，聲音仍從手機播放；使用者希望投到電視時聲音也從電視出來。

## What Changes

- 投螢幕時同時擷取手機正在播放的聲音（Android 10 起的「播放音訊擷取」，需要錄音權限），
  編成 AAC（48 kHz 立體聲、128 kbps）跟畫面走同一條連線送到電視。
- 「AVD 鏡頭接收」解碼後從電視喇叭播出；電視與手機都要更新（協定版本 3，交握時電視回報 `audio`）。
- 舊版接收端照常只收畫面；手機低於 Android 10、未允許錄音、或擷取失敗時，照常只投畫面，狀態列註明「電視無聲」。
- 網路壅塞時聲音與畫面一樣丟舊的，不累積延遲。

## Non-goals

- 不做精確的影音同步：兩邊都「收到就播」，延遲相近（約 0.1～0.3 秒）。
- 不把手機設成靜音：手機是否同時出聲由使用者以音量鍵決定（是否影響擷取需實機確認）。
- App 自己禁止擷取聲音（`allowAudioPlaybackCapture=false`）時無法取得，這類 App 電視沒有聲音。

## Impact

- `android/camstream`：AUDIO_CONFIG、AUDIO 訊息與 JUnit；協定版本 3。
- `android/app`：新增 `ScreenAudioCapture`；`HotspotCameraLink` 送聲音（佇列上限）；
  `ScreenMirrorService` 連上電視時開始擷取、前景服務加 microphone 類型；`ScreenMirrorPlugin` 先要求錄音權限。
- `android/tvreceiver`：新增 `AudioPlayer`（AAC 解碼 + AudioTrack）；交握回報 `audio: true`。
