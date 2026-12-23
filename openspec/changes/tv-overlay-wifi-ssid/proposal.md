## Why

v1.0.183 在小米電視（Android 9 / API 28）浮窗只顯示「Wi-Fi」，實際 SSID 是 F8。
- 這台的 `NetworkInfo.getExtraInfo()` 沒有帶 SSID。
- `WifiManager.getConnectionInfo()` 沒有定位權限時，Android 8.1 起回傳 `<unknown ssid>`。

## What Changes

- **主要做法**：App 已有 DUMP 權限，改解析 `dumpsys wifi` 的「mWifiInfo SSID: F8, BSSID: …」。
  - 不需定位權限，也不受系統「定位」開關影響。
  - 每個網路只查一次（以 Network 區分），在一次性執行緒 avd-mem-ssid 執行，找到該行就停止讀取，10 秒逾時。
- **備援**：Manifest 加 `ACCESS_COARSE_LOCATION`、`ACCESS_FINE_LOCATION`、`ACCESS_BACKGROUND_LOCATION`。
  - 都是執行期權限，以 adb 授權。
  - 有授權時先用 `WifiManager.getConnectionInfo()`。
- **讀取順序**：
  1. `NetworkInfo.getExtraInfo()`
  2. `WifiManager`（有定位權限時）
  3. `dumpsys wifi`（有 DUMP 時）
  4. 都取不到仍顯示「Wi-Fi」
- log 記名稱來源與取不到的原因。

## Non-goals

- 不改前景服務類型（維持 connectedDevice），不在執行期跳出權限要求。
- 不動浮窗版面、網速、時間、圓點、自動清理、AVDMEM01。

## Impact

- `android/tvreceiver`：
  - `NetSpeed.parseDumpsysWifiSsid`（含 JUnit）。
  - `MemMonitor`：讀取順序、快取、一次性查詢。
  - AndroidManifest：三個定位權限。
- 版本 1.0.183 → 1.0.184。
