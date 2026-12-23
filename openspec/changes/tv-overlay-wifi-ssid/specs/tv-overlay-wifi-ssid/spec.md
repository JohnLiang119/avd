## ADDED Requirements

### Requirement: 沒有定位權限也能顯示 Wi-Fi 名稱
連上 Wi-Fi 時，浮窗 SHALL 依序以 `NetworkInfo.getExtraInfo()`、`WifiManager`（有定位權限時）、
`dumpsys wifi` 的 mWifiInfo（有 DUMP 權限時）取得 SSID 並顯示；都取不到時 MUST 顯示「Wi-Fi」。
`dumpsys wifi` 每個網路 MUST 只查一次。

#### Scenario: 有 DUMP、沒有定位權限
- **WHEN** Android 9 電視連上 SSID 為 F8 的 Wi-Fi，App 有 DUMP、沒有定位權限
- **THEN** 浮窗顯示「F8」，logcat 記「浮窗連線名稱：F8（WIFI，dumpsys wifi）」

#### Scenario: 都沒有授權
- **WHEN** 沒有 DUMP 也沒有定位權限
- **THEN** 浮窗顯示「Wi-Fi」，logcat 註明取不到的原因
