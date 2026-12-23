## D1 取得名稱（MemMonitor，avd-mem 執行緒）

- 沿用網路速度的 1 秒取樣（`netTick`），每 5 次（5 秒）查一次；取樣開始時立即查。
  - 取樣只在浮窗已顯示、螢幕亮著、不在螢幕保護程式時進行，名稱也一樣。
- `ConnectivityManager.getActiveNetworkInfo()`（ACCESS_NETWORK_STATE 已宣告）：
  - 沒有或未連線：「未連線」。
  - TYPE_WIFI：
    1. `NetworkInfo.getExtraInfo()`：Android 9 為帶引號的 SSID，不需定位權限。
    2. 取不到時改用 `WifiManager.getConnectionInfo().getSSID()`（需 ACCESS_WIFI_STATE；Android 9 還要定位權限與定位開啟，否則為 `<unknown ssid>`）。
    3. 都取不到：「Wi-Fi」。
  - TYPE_ETHERNET：「有線網路」；TYPE_MOBILE 類：「行動網路」；TYPE_VPN：「VPN」；其他：「網路」。
- SSID 整理（`NetSpeed.cleanSsid`）：
  - 去掉前後空白與成對的引號。
  - 空字串、`<unknown ssid>`、`0x`（隱藏網路）視為取不到。
- 名稱改變時記一行：「浮窗連線名稱：客廳5G（WIFI）」。
- 讀取失敗（例外）時名稱為空字串，不顯示，不影響網速。

## D2 版面（MemOverlay）

- 由右到左：圓點欄、8 dp、網速區塊（寬度固定，同 v1.0.180）、名稱、兩個空白、時間。
- 網速區塊與圓點位置固定。
  - 名稱靠右貼著網速；「  ↓」本身帶兩個空白當間隔。
  - 時間靠右貼著名稱左邊；名稱為空時貼著網速，與 v1.0.181 相同。
- 名稱最寬 160 dp，超過以「…」截斷（`TextUtils.ellipsize`），只在名稱改變時計算一次。
- 視窗寬度含名稱的最大寬度，建立時算好，之後不變。視窗透明，名稱較短時左邊只是空白。
- 文字樣式同網速：15 sp 白字、黑色半透明描邊。

## 風險

- Android 10 起 `getExtraInfo()` 不再帶 SSID；沒有定位權限時會顯示「Wi-Fi」。目標電視為 Android 9。
