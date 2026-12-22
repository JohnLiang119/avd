## ADDED Requirements

### Requirement: 查完 App 名稱後釋放資源表
查前幾名時若有新載入的 App 名稱，系統 SHALL 在同一條一次性背景執行緒送出結果後，
做兩輪 GC 與 finalization 釋放已不再使用的 App 資源表，並在 logcat 記錄載入數與耗時。
這個動作 MUST NOT 在主執行緒執行，且沒有新載入時 MUST NOT 執行。

#### Scenario: 開啟等待畫面
- **WHEN** 程序啟動後第一次開啟等待畫面，查詢載入 12 個 App 名稱
- **THEN** 查詢結束後 logcat 有一行「查 App 名稱載入 12 個資源表，已釋放」，之後畫面可見時的 .apk mmap 明顯低於 v1.0.176

#### Scenario: 名稱都已快取
- **WHEN** 30 秒後再次查詢，前 12 名都已有名稱快取
- **THEN** 不執行 GC

### Requirement: 等待畫面明細的 App 名稱對照
系統名稱過於籠統的 App SHALL 在等待畫面明細改用較清楚的名稱：`com.google.android.katniss` 顯示「Google 助理」。
右上角浮窗與 AVDMEM01 的名稱 MUST NOT 改變。

#### Scenario: katniss
- **WHEN** 明細包含 com.google.android.katniss（系統名稱「Google」）
- **THEN** 顯示「Google 助理」；AVDMEM01 的 top 仍為 "com.google.android.katniss"
