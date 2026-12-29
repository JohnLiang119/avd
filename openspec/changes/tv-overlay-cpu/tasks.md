## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格（含 AOSP 9 SELinux 政策查證）。

## 2. 實作

- [x] 2.1 `CpuUsage`（純邏輯）與 JUnit：
  - `/proc/stat` 解析與增量計算。
  - `dumpsys cpuinfo` 解析（TOTAL、區間、被擋的訊息）。
  - 閒置統計的計算（平均、排除未確認核心、晚入帳）。
  - 顏色邊界 60／61／85／86。
- [x] 2.2 `CpuSampler`：來源選擇、讀檔、背景執行 dumpsys、log。
- [x] 2.3 `MemMonitor` 每 5 秒取樣並送出；`MemOverlay` CPU 欄與加寬。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
  - TVReceiver JUnit 105 個通過（新增 `CpuUsageTest` 15 個）。
  - `/proc/stat` 的計算在雲端 Linux 機器實測：閒置 1%、四核心中一個滿載 25%。
  - 核心閒置統計無法在雲端實測（該機器沒有 cpuidle 驅動），只有單元測試。
  - npm test 632 個通過；vue-tsc、build 通過。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 TVReceiver APK。
  - 開發分支 run 52561003362 成功（含 `:tvreceiver:testDebugUnitTest`）。
  - 進版 1.0.199，PR #47 合併，main run 52561917663 成功。
  - Release v1.0.199 含 TVReceiver_1.0.199.apk（149,246 bytes），dex 內含 `CpuSampler`、`CpuUsage$IdleWindow`。
- [ ] 3.3 實機（使用者）：
  - logcat 的「浮窗 CPU：來源 …」顯示實際用到哪個來源。
  - 數值與 `adb shell top` 的整機使用率大致相符。
  - 有線網路時照常顯示；網速與圓點位置不變。
