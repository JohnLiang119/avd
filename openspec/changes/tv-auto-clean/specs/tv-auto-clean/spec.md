## ADDED Requirements

### Requirement: 紅燈持續時自動清理背景 App
記憶體狀態為紅連續 ≥ 30 秒、螢幕亮著且不在螢幕保護程式、沒有在串流、距上次清理 ≥ 120 秒、且總開關為開時，
系統 SHALL 依最後使用時間由舊到新，對最多 3 個候選 App 呼叫 `ActivityManager.killBackgroundProcesses`，
殺完等 3 秒再讀 MemAvailable 並記錄。
系統 MUST NOT 使用 pm clear、pm disable、pm uninstall 或 force-stop，且每輪之後 MUST 遵守冷卻，不連續追殺。

#### Scenario: 紅燈 30 秒
- **WHEN** 開多個 App 使記憶體維持紅燈 30 秒以上
- **THEN** logcat 出現「自動清理：紅燈持續 NN 秒，可用 XXM → 殺了 …（依序），3 秒後可用 YYM」，最多 3 個

#### Scenario: 冷卻
- **WHEN** 清理後仍為紅燈
- **THEN** 下一次清理與上一次相隔至少 120 秒

#### Scenario: 串流中
- **WHEN** 串流中進入紅燈並持續 30 秒
- **THEN** 不清理，logcat 記「串流中，略過」

#### Scenario: 關閉總開關
- **WHEN** 執行 `am broadcast -a com.mattpocock.avd.tvreceiver.AUTO_CLEAN --ez enabled false` 後紅燈持續
- **THEN** 不清理，logcat 記「總開關關閉，略過」

### Requirement: 只清不重要的背景 App
候選 App SHALL 同時符合：
- 不是前景、60 秒內沒進過前景。
- 不在絕對不殺清單（前綴比對，含 `protected_extra`）。
- 所有程序都在背景層級，且沒有前景服務、沒有播放音訊、沒有常駐通知。
- 不是系統核心（uid < 10000、persistent）。

任何一項資訊取不到時 MUST 整輪不殺。

#### Scenario: 保護清單
- **WHEN** Netflix、SmartTube、LiTV、HGTV、PrimeKey、Projectivy 在背景
- **THEN** 都不被清理；Prime 鍵單按／雙按仍有效

#### Scenario: 沒有候選
- **WHEN** 紅燈觸發但所有背景 App 都不符合條件
- **THEN** logcat 記「自動清理：紅燈持續 NN 秒，沒有可清的背景 App」

### Requirement: 清理結果可觀察
系統 SHALL 在等待畫面記憶體區塊顯示「上次自動清理：HH:mm 殺 N 個，+XXM」（沒有清理過不顯示），
並在 AVDMEM01 加入 `autoClean`（enabled、lastRunTs、lastKilled、lastGainMB），其他欄位格式 MUST 不變。
右上角浮窗 MUST NOT 增加文字。

#### Scenario: 清理後
- **WHEN** 一次清理殺了 2 個 App，可用增加 312 MB
- **THEN** 等待畫面顯示「上次自動清理：15:07 殺 2 個，+312M」，AVDMEM01 的 autoClean.lastKilled 有 2 個套件名
