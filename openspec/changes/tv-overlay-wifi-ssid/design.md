## D1 讀取順序（MemMonitor.updateConnectionName，每 5 秒）

只在目前預設網路是 Wi-Fi 時：
1. `NetworkInfo.getExtraInfo()`：部分 Android 9 為 SSID；這台小米沒有。
2. 有 ACCESS_FINE_LOCATION 或 ACCESS_COARSE_LOCATION 時：`WifiManager.getConnectionInfo().getSSID()`。
   - 沒有授權時不呼叫。
3. 有 DUMP 時，用 `dumpsys wifi` 的結果（D2）。
   - 這個網路還沒查過：開始查詢，名稱先維持原狀，查完立刻更新，不會先閃「Wi-Fi」。
4. 都取不到：「Wi-Fi」。

其他：
- 名稱改變時記一行，含來源：「浮窗連線名稱：F8（WIFI，dumpsys wifi）」。
- 取不到時附原因：「，取不到 Wi-Fi 名稱（沒有定位權限、dumpsys wifi 沒有 SSID）」。

## D2 dumpsys wifi

- 快取鍵：`ConnectivityManager.getActiveNetwork()` 的 `toString()`（netId）。
  - 換網路（包含切換 SSID）一定會換 netId，所以每個網路只查一次。
  - 不是 Wi-Fi 或沒有連線時清掉快取。
  - API < 23 以固定鍵代替，靠斷線清快取。
- 查詢：
  - 在一次性執行緒 avd-mem-ssid 執行，同時只有一個。
  - 逾時 10 秒，由監控執行緒的 Handler 強制結束。
  - 結果（可能為 null）連同網路鍵存成一個不可變物件。
  - 失敗也存成 null，同一個網路不重試。
- 解析（`NetSpeed.parseDumpsysWifiSsid`）：
  - 第一個 trim 後以「mWifiInfo 」開頭的行，取「SSID: 」到「, BSSID:」之間，再交給 `cleanSsid`。
    - Android 9 不加引號；新版可能加引號，`cleanSsid` 會去掉。
    - `<unknown ssid>` 視為取不到。
  - 讀到該行就停止，並結束 dumpsys 程序；最多讀 50000 行。
  - 「Permission Denial」「Can't find service」回傳 null。

## D3 定位權限（備援；Android 10 以上的說明）

- Android 8.1／9：
  - 需 ACCESS_COARSE_LOCATION（或 FINE），且系統「定位」必須開啟。
  - 背景服務可以讀。
- Android 10 以上：
  - targetSdk 36 需 ACCESS_FINE_LOCATION，且「定位」必須開啟。
  - 浮窗由前景服務繪製，但服務類型是 connectedDevice，系統不把它視為前景定位。
    沒有畫面在前景時，必須另外授權 ACCESS_BACKGROUND_LOCATION，或把前景服務改為 location 類型。
  - 選擇宣告 ACCESS_BACKGROUND_LOCATION（adb 授權）：
    - 改成 location 類型的前景服務，Android 14 起需 FOREGROUND_SERVICE_LOCATION。
    - 而且啟動服務時沒有定位權限會丟 SecurityException，讓接收端無法啟動，風險較大。
- 有 DUMP 時不需要以上任何一項。
