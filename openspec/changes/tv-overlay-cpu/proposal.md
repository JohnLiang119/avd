## Why

浮窗已顯示時間、連線名稱、訊號強度與網速，使用者希望同時看到整機 CPU 使用率，判斷電視是不是忙不過來。

## What Changes

- **顯示位置**：訊號強度右邊，浮窗改為
  「2026/12/29(二) 8:43  John -47  CPU 23%  ↓ 0.0 MB/s  ↑ 0.0 MB/s  ●」。
- **數值**：整機 CPU 使用率（所有核心合計，0～100%），整數。
- **更新**：每 5 秒，與連線名稱、訊號強度同一拍。
- **顏色**：60% 以下綠、61～85% 黃、86% 以上紅。只有數字上色，「CPU」維持白字；黑色描邊不變。
- **讀不到就不顯示**：沒有可用來源、或還沒有兩次取樣可以相減時，整個「CPU xx%」不畫，不顯示假的 0%。
- **有線網路**：CPU 照常顯示（與 Wi-Fi 無關）。
- **版面**：浮窗往左加寬一個「  CPU 100%」的寬度，網速與圓點位置不變。
  數字在固定寬度的欄位裡靠右，位數改變時左邊的名稱與時間不會跟著跳動。

### 資料來源（依序嘗試，第一個可用的就用）

Android 9 的一般 App 讀不到 `/proc/stat`，也找不到 `cpuinfo` 服務（查 AOSP 9 的 SELinux 政策確認，見 design D1），
因此準備三個來源，實際用到哪一個記在 logcat：

1. `/proc/stat`：最準、最即時；多數 Android 9 裝置會被擋。
2. `dumpsys cpuinfo` 的 TOTAL 行（使用者指定）：需要 `DUMP` 與 `PACKAGE_USAGE_STATS`；
   是系統兩次取樣之間的平均，不是即時值（見 design D3）。
3. 核心閒置統計（`/sys/devices/system/cpu/cpu*/cpuidle/state*/time`）：一般 App 讀得到，
   以「沒有閒置的時間」推算使用率，是估計值（見 design D4）。

## Non-goals

- 不顯示各核心或各程序的使用率。
- 不取得 root、不改系統設定。
- 不在手機 App 顯示。

## Impact

- `android/tvreceiver`：
  - 新增 `CpuUsage`（純邏輯：解析、計算、顏色；JUnit）。
  - 新增 `CpuSampler`（讀檔、執行 dumpsys、選擇來源）。
  - `MemMonitor`：每 5 秒取一次 CPU，與其他欄位一起送給浮窗。
  - `MemOverlay`：CPU 欄與加寬。
- 不新增權限（`DUMP`、`PACKAGE_USAGE_STATS` 已宣告）。
- 版本 patch +1。
