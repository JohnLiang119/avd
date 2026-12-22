## ADDED Requirements

### Requirement: 浮窗顯示網路速度
有浮窗權限時，右上角浮窗 SHALL 在圓點左側同一排顯示「↓ <下載> MB/s  ↑ <上傳> MB/s」，白字加半透明黑色描邊。
數值 SHALL 小於 0.1 時顯示 0.0、未滿 10 時一位小數、≥ 10 時整數；1 MB = 1,048,576 bytes。
視窗大小 MUST 固定，圓點的位置、大小、顏色與切換邏輯 MUST 與 v1.0.179 相同。

#### Scenario: 閒置
- **WHEN** 電視沒有大量網路傳輸
- **THEN** 右上角顯示圓點與「↓ 0.0 MB/s  ↑ 0.0 MB/s」或接近 0 的數字

#### Scenario: 串流
- **WHEN** 手機開始串流鏡頭畫面到電視
- **THEN** 下載值明顯上升；停止串流後回到 0.0 附近

#### Scenario: 黃燈、紅燈
- **WHEN** 記憶體狀態變成黃或紅
- **THEN** 圓點換色變大，速度文字照常顯示，位置不動

### Requirement: 網路速度取樣
系統 SHALL 每 1 秒讀 `TrafficStats.getTotalRxBytes()`／`getTotalTxBytes()`，以兩次差值除以實際經過時間
（`SystemClock.elapsedRealtime()`）計算速度，顯示最近 2 次的平均。
回傳 UNSUPPORTED 時 SHALL 改讀 `/proc/net/dev`，加總排除 lo 的所有介面；來源切換時 SHALL 在 logcat 記一行。
計數器變小時該方向當次 MUST 顯示 0，MUST NOT 出現負數或暴衝。

#### Scenario: 計數器歸零
- **WHEN** 網路重啟使累計位元組變小
- **THEN** 當次顯示 0.0，下一次起恢復正常

#### Scenario: TrafficStats 不支援
- **WHEN** TrafficStats 回傳 -1
- **THEN** logcat 記一行改讀 /proc/net/dev，速度照常顯示

### Requirement: 網路速度取樣的開關
系統 SHALL 只在浮窗已顯示、螢幕亮著、不在螢幕保護程式時取樣；串流中 SHALL 照常取樣。
取樣 MUST 在既有的低優先權監控執行緒執行，MUST NOT 新增執行緒，MUST NOT 占用解碼或網路執行緒。

#### Scenario: 螢幕關閉
- **WHEN** 電視螢幕關閉或進入螢幕保護程式
- **THEN** 停止每秒取樣，logcat 記「網路速度取樣停止」；螢幕亮起後恢復
