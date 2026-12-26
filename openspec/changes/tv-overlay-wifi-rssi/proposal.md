## Why

浮窗已顯示 Wi-Fi 名稱，使用者希望在名稱右邊看到訊號強度，判斷電視的 Wi-Fi 是否夠穩。

## What Changes

- **顯示位置**：浮窗改為「2026/12/25 8:43  MX4300_5G -63  ↓ 0.0 MB/s  ↑ 0.0 MB/s  ●」，訊號強度在名稱右邊，中間一個空白。
- **數值**：RSSI（dBm），來源 `WifiManager.getConnectionInfo().getRssi()`。
  - 只需既有的 ACCESS_WIFI_STATE，不需定位權限（Android 9 讀 RSSI 不受定位限制）。
- **不顯示的情況**：
  - -127（`WifiInfo.INVALID_RSSI`）視為無效。
  - 0 以上也視為無效（不可能的值）。
- **顏色**：-60 以上綠、-61～-75 黃、-76 以下紅。數字保留原本的黑色描邊，在亮的畫面上也看得清楚。
- **更新**：每 5 秒，與連線名稱同一次查詢。
- **有線網路或未連線**：不顯示。
- **版面**：浮窗往左加寬一個「 -126」的寬度。
  - 圓點、網速位置不變；名稱與時間靠右貼著訊號強度，沒有訊號強度時貼著網速（與現在相同）。

## Non-goals

- 不改連線名稱的取得方式（extraInfo、WifiManager、dumpsys wifi）。
- 不顯示訊號格數或頻段。

## Impact

- `android/tvreceiver`：
  - `NetSpeed`：訊號強度的有效判斷、文字與顏色（純邏輯，JUnit）。
  - `MemMonitor`：每 5 秒讀 RSSI（只在 Wi-Fi），與名稱一起送給浮窗；顯示與否改變時記 log。
  - `MemOverlay`：訊號強度欄，視窗加寬。
- 版本 patch +1。
