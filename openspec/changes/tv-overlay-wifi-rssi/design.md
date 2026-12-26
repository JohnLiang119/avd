## D1 讀取（MemMonitor）

- **時機**：`netTick` 每 5 次（5 秒）呼叫一次 `updateRssi()`，與 `updateConnectionName()` 同一拍。
  - 分開成兩個方法，因為名稱的 dumpsys 查詢會提早 return，不能讓訊號強度跟著停住。
- **讀法**：
  - `getActiveNetworkInfo()` 已連線且為 TYPE_WIFI 時，讀 `WifiManager.getConnectionInfo().getRssi()`。
  - 其餘情況（有線、未連線、例外）一律記為「不顯示」。
- **log**：只在「顯示 ↔ 不顯示」切換時記一行，不隨數值變動洗版。
  - 例：「浮窗訊號強度：-63 dBm」「浮窗訊號強度：不顯示（有線網路）」。

## D2 純邏輯（NetSpeed）

- `rssiValid(rssi)`：`-127 < rssi < 0`。
- `rssiText(rssi)`：有效時為數字字串（例如 "-63"），否則空字串。
- `rssiColor(rssi)`：
  - `rssi >= -60`：綠 0xFF22C55E。
  - `-75 <= rssi <= -61`：黃 0xFFFACC15。
  - `rssi <= -76`：紅 0xFFEF4444（比圓點的深紅亮，電視上較易讀）。

## D3 版面（MemOverlay）

- **欄寬**：訊號強度欄最大寬度＝空白＋「-」＋3 個最寬數字（涵蓋「 -126」），加進 `speedLeft` 與視窗寬度。建立時算好，之後不變。
- **畫法**（由網速左緣往左）：
  1. 訊號強度靠右貼著網速，以對應顏色畫字，描邊不變。
  2. 有訊號強度時隔一個空白畫名稱；沒有時名稱直接貼著網速（與原本相同）。
  3. 時間隔兩個空白貼著名稱；名稱與訊號強度都沒有時貼著網速。
- **重畫**：`setStatus` 多一個 RSSI 整數，內容改變才重畫。
