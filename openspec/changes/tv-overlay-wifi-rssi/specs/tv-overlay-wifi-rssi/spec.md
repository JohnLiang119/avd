## ADDED Requirements

### Requirement: 浮窗顯示 Wi-Fi 訊號強度
浮窗 SHALL 在 Wi-Fi 名稱右邊以 RSSI（dBm）顯示訊號強度，來源為 WifiManager 的連線資訊，每 5 秒更新；
數值 -127 或 0 以上 MUST NOT 顯示；有線網路或未連線時 MUST NOT 顯示；
顏色依強弱為 -60 以上綠、-61～-75 黃、-76 以下紅；圓點與網速的位置 MUST 不變。

#### Scenario: Wi-Fi 訊號普通
- **WHEN** 電視連 Wi-Fi「MX4300_5G」，RSSI 為 -63
- **THEN** 浮窗顯示「MX4300_5G -63」，-63 為黃色

#### Scenario: 有線網路
- **WHEN** 電視改用有線網路
- **THEN** 只顯示「有線網路」，不顯示訊號強度

#### Scenario: 無效值
- **WHEN** WifiManager 回傳 -127
- **THEN** 不顯示訊號強度
