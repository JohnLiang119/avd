## ADDED Requirements

### Requirement: 電視記憶體監控
「AVD 鏡頭接收」SHALL 在既有的 `ReceiverService` 程序內定期讀取 `/proc/meminfo` 的 MemAvailable 並分級，
不新增程序或服務，且 MUST NOT 關閉或清除任何 App。

#### Scenario: 一般輪詢
- **WHEN** 電視螢幕亮著、沒有影像串流
- **THEN** 每 5 秒取樣一次

#### Scenario: 串流中降頻
- **WHEN** 手機正以 AVDCAM01 傳送影像
- **THEN** 每 10 秒取樣一次，且不執行 dumpsys

#### Scenario: 螢幕關閉或螢幕保護
- **WHEN** 螢幕關閉或螢幕保護程式啟動
- **THEN** 每 30 秒取樣一次；螢幕恢復時立即取樣

### Requirement: 狀態分級與遲滯
系統 SHALL 依 MemAvailable 分為綠（≥ 500 MB）、黃（300～500 MB）、紅（< 300 MB）；
變差 MUST 立即切換，好轉 MUST 多 30 MB 且目前狀態已維持 10 秒才切換。

#### Scenario: 壓力上升
- **WHEN** 狀態為綠，取樣得到 MemAvailable 280 MB
- **THEN** 立即切為紅

#### Scenario: 在門檻附近擺動
- **WHEN** 狀態為黃，MemAvailable 在 490～520 MB 之間變動
- **THEN** 維持黃，不閃爍

#### Scenario: 壓力解除
- **WHEN** 狀態為紅已超過 10 秒，MemAvailable 升到 540 MB
- **THEN** 切為綠

### Requirement: 右上角浮窗
有浮窗權限時，系統 SHALL 在右上角顯示唯一一個不可聚焦、不攔截按鍵的浮窗：綠為半透明小圓點，黃／紅為顯示可用量的膠囊；
沒有權限時 MUST 不顯示且不閃退，並在接收端畫面顯示 adb 授權指令。

#### Scenario: 綠色
- **WHEN** 狀態為綠
- **THEN** 右上角只有一個 12 dp 半透明綠點

#### Scenario: 黃或紅
- **WHEN** 狀態為黃或紅
- **THEN** 浮窗展開為黃底或紅底膠囊「可用 <MB>M」；有前幾名資料時加一行 App 名稱與 MB

#### Scenario: 未授權
- **WHEN** `Settings.canDrawOverlays()` 為 false
- **THEN** 不顯示浮窗，監控與記錄照常；接收端等待畫面顯示
  「記憶體浮窗未授權，請執行：adb shell appops set com.mattpocock.avd.tvreceiver SYSTEM_ALERT_WINDOW allow」

#### Scenario: 授權後
- **WHEN** 服務執行中以 adb 授權浮窗
- **THEN** 下一次取樣後浮窗出現，不需重開 App

#### Scenario: 防燒屏
- **WHEN** 浮窗已顯示 10 分鐘
- **THEN** 位置在 ±4 dp 內輕微位移

### Requirement: 記憶體前幾名（選用）
已授權 `DUMP` 時，系統 SHALL 在黃／紅且距上次 ≥ 30 秒時執行 `dumpsys meminfo`，取「Total PSS by process」前 3 名 App 並快取；
meminfo 服務找不到時 SHALL 改用 `dumpsys activity oom` 的 lastPss；失敗或沒權限 MUST 只顯示可用量、不顯示錯誤。

#### Scenario: 有權限
- **WHEN** 狀態為黃，已授權 DUMP
- **THEN** 浮窗第二行顯示前 2 名 App 名稱與 MB，JSON 的 top 有前 3 名

#### Scenario: meminfo 服務被擋
- **WHEN** dumpsys meminfo 印出「Can't find service: meminfo」
- **THEN** 改用 dumpsys activity oom 的 lastPss 排出前 3 名，JSON 的 topSource 為 "oom"

#### Scenario: 沒有權限
- **WHEN** 沒有授權 DUMP
- **THEN** 不執行 dumpsys，浮窗只顯示可用量，top 為空陣列

### Requirement: 記錄與遠端查詢
系統 SHALL 在記憶體內保留每分鐘一筆、上限 1500 筆的環狀紀錄，不寫檔；
8765 埠收到開頭 `AVDMEM01` 時 SHALL 回一行 JSON 後關閉連線，且 MUST NOT 影響 `AVDCAM01` 影像連線。

#### Scenario: 查詢
- **WHEN** 以 `printf AVDMEM01 | nc <電視> 8765` 查詢
- **THEN** 收到一行 JSON，含 avail、total、swapTotal、swapUsed、state、lowMemory、threshold、top、topAge、topStatus、topSource、
  poll、overlay、dump、ts，
  以及最近 60 分鐘的 history（[時間戳, avail]）

#### Scenario: 串流中查詢
- **WHEN** 影像串流進行中送 AVDMEM01
- **THEN** 收到 JSON，影像串流不中斷、不切換

#### Scenario: 開機
- **WHEN** 電視重開機
- **THEN** 服務自動啟動，8765 埠與浮窗恢復
