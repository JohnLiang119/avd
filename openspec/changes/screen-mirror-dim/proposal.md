## Why

使用者希望投螢幕時手機能「黑屏」、電視繼續播。但手機螢幕一關就不再產生畫面，影片 App 也會暫停，電視跟著停。
可行的折衷：手機亮度調到最低（OLED 近乎全黑、省電），並保持螢幕不自動關閉。

## What Changes

- 投螢幕狀態列新增「投螢幕時手機調暗」開關，預設關，偏好存在 localStorage。
- 畫面送到電視時，把手機亮度設為最低、改為手動亮度，並以螢幕常亮鎖保持不關閉（最長 6 小時）。
  電視斷線、關閉開關或停止時還原。
- 需要系統的「修改系統設定」權限。開關打開但沒有權限時：
  - 開啟系統授權頁面；回到 AVD 時自動重試調暗。
  - 狀態列註明「需允許修改系統設定」。
- 還原要可靠：
  - 原亮度與亮度模式存在 SharedPreferences，App 下次啟動（服務未執行時）會還原。
  - 只在目前亮度仍是調暗值時還原；使用者自己調過亮度就不蓋回，這次投放也不再自動調暗。

## Non-goals

- 不關閉螢幕（做不到持續投放）。
- 不用黑色遮罩：遮罩也會被擷取，電視跟著變黑。

## Impact

- `android/app`：
  - 新增 `PhoneDimmer`。
  - `ScreenMirrorService` 新增 ACTION_SET_DIM 與狀態欄位 phoneDimmed、dimNote。
  - `ScreenMirrorPlugin` 新增 `setDimPhone`、`requestDimPermission`，handleOnResume 時重試調暗。
  - Manifest 新增 WRITE_SETTINGS。
- 前端：`screenMirror.ts`（vitest）、`App.vue` 開關。
