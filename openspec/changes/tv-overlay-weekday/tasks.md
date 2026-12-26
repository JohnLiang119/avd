## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic.overlayWeekday`、`overlayDateTime`。JUnit：
  - 2026/12/25 為五、2026/12/27 為日、2027/01/01 為五。
  - 午夜前後的邊界、1970 年以前。
  - 1900～2200 每天與 java.time 比對。
- [x] 2.2 `MemMonitor` 改用 `overlayDateTime`；`MemOverlay` 日期與時間欄加寬。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
  - TVReceiver JUnit 90 個通過（新增星期 3 個）。
  - npm test 632 個通過；vue-tsc、build 通過。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 TVReceiver APK。
  - 開發分支 run 51907830097 成功（含 `:tvreceiver:testDebugUnitTest`）。
  - 進版 1.0.198，PR #46 合併，main run 51908329971 成功。
  - Release v1.0.198 含 TVReceiver_1.0.198.apk（141,926 bytes），dex 內含 `overlayWeekday`、`overlayDateTime`。
- [ ] 3.3 實機（使用者）：浮窗顯示「2026/12/25(五) 8:43」，其他欄位與圓點位置不變。
