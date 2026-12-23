## Why

浮窗已顯示時間與網路上傳、下載速度，但看不出電視目前走哪個網路（哪一個 Wi-Fi、或有線）。
家裡有多個 Wi-Fi 或同時接有線時，速度異常要先知道連的是哪一個。

## What Changes

- 浮窗同一排改為「3:45  客廳5G  ↓ 1.2 MB/s  ↑ 0.3 MB/s  ●」：連線名稱在時間與網速之間，靠右貼著網速。
- 名稱：
  - Wi-Fi 顯示網路名稱（SSID），取不到時顯示「Wi-Fi」。
  - 有線顯示「有線網路」，行動網路顯示「行動網路」，VPN 顯示「VPN」，其他顯示「網路」。
  - 沒有連線顯示「未連線」。
- 名稱過長時以「…」截斷（最寬 160 dp），視窗大小固定不變；圓點、網速位置不動。
- 名稱沿用網路速度的 1 秒取樣，每 5 秒查一次；只在名稱改變時記 log。
- Manifest 加 `ACCESS_WIFI_STATE`（一般權限，安裝即授予），作為 Wi-Fi 名稱的備援讀法。

## Non-goals

- 不動：圓點顏色與遲滯、網速計算與格式、時間、取樣開始／停止條件、自動清理、AVDMEM01。
- 不要求定位權限：Android 9 的 Wi-Fi 名稱以 `NetworkInfo.getExtraInfo()` 取得，不需定位。

## Impact

- `android/tvreceiver`：`NetSpeed`（名稱整理，含 JUnit）、`MemMonitor`（每 5 秒讀連線）、`MemOverlay`（版面）、AndroidManifest。
- 版本 1.0.182 → 1.0.183。
