## ADDED Requirements

### Requirement: 浮窗顯示整機 CPU 使用率
浮窗 SHALL 在 Wi-Fi 訊號強度右邊以「CPU 23%」顯示整機 CPU 使用率（所有核心合計，0～100% 的整數），每 5 秒更新；
數字顏色 MUST 為 60% 以下綠、61～85% 黃、86% 以上紅，並保留黑色描邊；
讀不到時 MUST NOT 顯示（不得顯示假的 0%）；有線網路時 SHALL 照常顯示；
浮窗 SHALL 往左加寬，網速與圓點的位置 MUST 不變。

#### Scenario: Wi-Fi 與 CPU 同時顯示
- **WHEN** 電視連 Wi-Fi「John」、訊號 -47，CPU 使用率 23%
- **THEN** 浮窗顯示「John -47  CPU 23%」，23% 為綠色

#### Scenario: 有線網路
- **WHEN** 電視使用有線網路，CPU 使用率 70%
- **THEN** 浮窗顯示「有線網路  CPU 70%」，70% 為黃色

#### Scenario: 讀不到
- **WHEN** 所有 CPU 資料來源都不可用
- **THEN** 浮窗不顯示 CPU，其他欄位照舊貼著網速

### Requirement: CPU 資料來源依序嘗試
系統 SHALL 依序嘗試 `/proc/stat`、`dumpsys cpuinfo` 的 TOTAL 行、核心閒置統計，使用第一個可用的來源，
並在來源改變時於 logcat 記錄使用的來源與其他來源不可用的原因。

#### Scenario: 服務被擋
- **WHEN** `/proc/stat` 讀不到，且 `dumpsys cpuinfo` 回應「Can't find service」
- **THEN** 改用核心閒置統計，並記錄前兩個來源不可用的原因
