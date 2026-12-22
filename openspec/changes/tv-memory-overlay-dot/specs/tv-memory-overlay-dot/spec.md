## ADDED Requirements

### Requirement: 浮窗只顯示顏色
有浮窗權限時，右上角浮窗在綠、黃、紅三種狀態 SHALL 都只顯示一個半透明圓點（alpha 0.5），以顏色表示狀態，
MUST NOT 顯示任何文字（App 名稱、MB、百分比、可用量）。
綠點 SHALL 維持 12 dp 與現行位置；黃、紅圓點 SHALL 為綠點的 1.2 倍、與綠點同圓心。
狀態分級、遲滯與取樣 MUST NOT 改變。

#### Scenario: 綠色
- **WHEN** 狀態為綠
- **THEN** 右上角只有一個 12 dp 半透明綠點，位置與 v1.0.178 相同

#### Scenario: 黃或紅
- **WHEN** 以記憶體壓力測試讓狀態變黃或紅
- **THEN** 右上角只有一個稍大的半透明黃點或紅點，沒有任何文字，也不展開成膠囊

#### Scenario: 切換時機
- **WHEN** 記憶體在 500 MB、300 MB 附近上下變動
- **THEN** logcat「記憶體狀態」的切換時機與 v1.0.178 相同（遲滯 +30 MB／10 秒）

### Requirement: 浮窗不觸發前幾名查詢
系統 MUST NOT 為了浮窗執行 dumpsys。前幾名查詢 SHALL 只在等待畫面可見時，
或收到 AVDMEM01 查詢且狀態為黃／紅、快取超過 30 秒時執行；
原有限制（串流中、螢幕關閉、未授權 DUMP、失敗後 10 分鐘內、同時一個）不變。
AVDMEM01 觸發查詢時 SHALL 最多等 3 秒，讓這次回應帶新結果，逾時回快取。
AVDMEM01 的 JSON 格式 MUST NOT 改變。

#### Scenario: 黃／紅、沒有人查
- **WHEN** 狀態為黃或紅、等待畫面不可見、也沒有 AVDMEM01 查詢
- **THEN** 不執行 dumpsys，logcat 沒有新的「記憶體前幾名」

#### Scenario: 黃／紅時查 AVDMEM01
- **WHEN** 狀態為紅，已授權 DUMP，前幾名快取超過 30 秒，送出 AVDMEM01
- **THEN** 立即查一次；回應的 top 是新結果、topAge 接近 0；logcat 有「記憶體前幾名（…，觸發：AVDMEM01，…）」

#### Scenario: 等待畫面
- **WHEN** 等待畫面可見
- **THEN** 明細照舊更新（綠燈也查，30 秒最多一次），logcat 顯示「觸發：等待畫面」
