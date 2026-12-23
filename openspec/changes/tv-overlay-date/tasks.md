## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic.overlayDate`（JUnit：已知日期、閏年、跨年、與 java.time 逐日比對）。
- [x] 2.2 `MemMonitor` 送出「日期 時間」；`MemOverlay` 時間欄寬含日期。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
  - JUnit 85 個通過（新增日期 2 個，含 1900–2200 年逐日與 java.time 比對）。
  - npm test 619 個通過；vue-tsc、build 通過。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.185、PR、合併、確認 Release 含 TVReceiver APK。
  - 開發分支 run 51376906609：APK、MSI 與 `:tvreceiver:testDebugUnitTest` 成功。
  - PR #42 合併，main run 51378117698 成功。
  - Release v1.0.185 含 TVReceiver_1.0.185.apk（127,536 bytes）。
- [ ] 3.3 實機（使用者）：浮窗顯示「2026/12/23 3:45」，跨午夜換日，網速與名稱位置不變。
