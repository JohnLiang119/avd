## ADDED Requirements

### Requirement: 浮窗顯示連線名稱
浮窗 SHALL 在時間與網路速度之間顯示目前預設網路的名稱：
- Wi-Fi 為 SSID，取不到時為「Wi-Fi」。
- 有線為「有線網路」。
- 沒有連線為「未連線」。

名稱 SHALL 每 5 秒更新一次，只在網路速度取樣期間進行。名稱過長 MUST 以「…」截斷，
浮窗大小、圓點與網速的位置 MUST 不因名稱改變。

#### Scenario: Wi-Fi
- **WHEN** 電視連上名為「客廳5G」的 Wi-Fi
- **THEN** 浮窗顯示「3:45  客廳5G  ↓ 1.2 MB/s  ↑ 0.3 MB/s」，logcat 記「浮窗連線名稱：客廳5G（WIFI）」

#### Scenario: 有線
- **WHEN** 電視以網路線連線
- **THEN** 浮窗顯示「有線網路」

#### Scenario: 斷線
- **WHEN** 拔掉網路線且沒有 Wi-Fi
- **THEN** 5 秒內浮窗顯示「未連線」，網速顯示 0.0
