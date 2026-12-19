## Decisions

### D1 沿用熱點傳輸與電視接收端
- `HotspotCameraLink` 負責尋找接收端、連線、送出佇列、丟格；新增 `startScreenEncoder(w, h)` 回傳編碼器的輸入 Surface，
  FORMAT 帶 rotation 0、不鏡像（螢幕畫面本來就是正的）。
- 電視端依 FORMAT 的寬高等比例放進螢幕：直式畫面左右留黑邊，橫式填滿。不需改電視端。

### D2 VirtualDisplay 只建一次
Android 14 起同一個 MediaProjection 只能 createVirtualDisplay 一次，所以：
- 開始時建一個 VirtualDisplay（名稱以 AVD 開頭，即時鏡頭不會把它當電視）。
- 沒連上時 Surface 為 null（不耗電編碼）。
- 連上或尺寸改變時，先 `setSurface(null)`，再建新編碼器、`resize`、`setSurface(新 Surface)`。
- 建 VirtualDisplay 前先註冊 MediaProjection.Callback（Android 14 規定）。
  `onStop`（使用者從狀態列停止分享）時結束；`onCapturedContentResize`（API 34）給出單一 App 分享時的實際大小。

### D3 尺寸
`CamStream.fitWithin(w, h, 1920, 1080)`：
- 依內容方向決定框（直式 1080×1920、橫式 1920×1080），等比例縮小（不放大）。
- 寬高向下取到 16 的倍數，最小 16，讓硬體編碼器接受。
- 手機轉向（DisplayListener）或分享內容大小改變時重算，不同才重建編碼器。

### D4 前景服務與狀態
- `ScreenMirrorService`：前景服務型別 mediaProjection，通知列顯示狀態與「停止」。
- 狀態以 JSON 推給前端：active、state（searching／connected／stopped／error）、tvName、width、height、fps、message。
- 前端純函式 `toMirrorStatus`、`describeMirrorStatus` 以 vitest 測試。

## Risks
- 手機畫面上的一切（含通知）都會出現在電視上。
- 部分 App 設定禁止螢幕擷取（FLAG_SECURE），那些畫面在電視上是黑的。
