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

- [ ] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 TVReceiver APK。
- [ ] 3.3 實機（使用者）：
  - logcat 的「浮窗 CPU：來源 …」顯示實際用到哪個來源。
  - 數值與 `adb shell top` 的整機使用率大致相符。
  - 有線網路時照常顯示；網速與圓點位置不變。
