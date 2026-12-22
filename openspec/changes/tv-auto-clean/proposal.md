## Why

小米電視（RAM 1.83 GB、zram 約 200 MB）可用記憶體低於 300 MB（紅燈）時，實測 swap 會用完、電視卡頓。
接收器目前只監控、不處理。使用者同意：紅燈持續一段時間後，自動關掉不重要的背景 App。
手動緩解（開發人員選項「背景處理程序限制＝最多 2 個」）每次重開機都會還原，需要不靠它也能自救的補強。

## What Changes

- **觸發**：紅燈（沿用現行判定與遲滯）連續 ≥ 30 秒、螢幕亮著且不在螢幕保護程式、沒有在串流、
  距上次 ≥ 120 秒、總開關開，全部成立才動作。
- **動作**：在一次性背景執行緒：
  - 只用 `ActivityManager.killBackgroundProcesses(pkg)`，依「最後使用時間」最久沒用的先，每輪最多 3 個。
  - 殺完等 3 秒再讀 MemAvailable。
  - 不論結果都遵守冷卻，不連續追殺。
  - 禁止 pm clear／disable／uninstall、force-stop。
- **候選條件**：四項全部成立才可殺：
  - 不是前景、60 秒內沒進過前景。
  - 不在絕對不殺清單（前綴比對，可用 SharedPreferences `protected_extra` 增加）。
  - 沒在做事：程序都在背景層級、沒有前景服務、沒在播放音訊、沒有常駐通知。
  - 不是系統核心。
  - 任何一項資訊取不到時，保守起見整輪不殺。
- **開關**：
  - SharedPreferences `auto_clean_enabled` 預設開。
  - adb：`am broadcast -a com.mattpocock.avd.tvreceiver.AUTO_CLEAN --ez enabled false`，只接受有 DUMP 權限的發送者（adb shell 有）。
- **可觀察性**：
  - logcat 記每次動作（含沒有候選時）與「串流中，略過」等原因。
  - 等待畫面記憶體明細加一行小字「上次自動清理：HH:mm 殺 N 個，+XXM」。
  - AVDMEM01 新增 `autoClean`。

## Non-goals

- 不動：圓點顏色與遲滯、網速與時間、前幾名查詢規則、串流流程、既有 AVDMEM01 欄位、右上角浮窗文字。
- 不殺前景、可見、前景服務、播放中或系統核心程序；不重新啟動被清掉的 App。

## Impact

- `android/tvreceiver`：
  - 新增 `CleanLogic`（純 Java：觸發判斷、解析、候選挑選、文字，含 JUnit）、`AutoCleaner`（收集資訊與清理）。
  - `MemMonitor`：觸發、開關、JSON、明細。
  - `ReceiverActivity`：明細一行。
  - `MemLogic`：JSON `autoClean`。
  - AndroidManifest：`KILL_BACKGROUND_PROCESSES`。
- 版本 1.0.181 → 1.0.182。
