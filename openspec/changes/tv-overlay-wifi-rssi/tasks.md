## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `NetSpeed`：`rssiValid`、`rssiText`、`rssiColor`（JUnit：邊界 -60／-61／-75／-76、-127、0）。
- [x] 2.2 `MemMonitor.updateRssi`、送出；`MemOverlay` 訊號強度欄與加寬。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
  - TVReceiver JUnit 87 個通過（新增訊號強度 2 個：有效值、顏色邊界 -60／-61／-75／-76）。
  - npm test 632 個通過；vue-tsc、build 通過。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 TVReceiver APK。
  - 開發分支 run 51900872383 成功（含 `:tvreceiver:testDebugUnitTest`）。
  - 進版 1.0.197，PR #45 合併，main run 51901766799 成功。
  - Release v1.0.197 含 TVReceiver_1.0.197.apk（141,608 bytes），dex 內含 `updateRssi`、`rssiColor`。
- [ ] 3.3 實機（使用者）：浮窗顯示「MX4300_5G -63」並依強弱變色；有線網路時不顯示。
