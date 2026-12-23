## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic.overlayDate`（JUnit：已知日期、閏年、跨年、與 java.time 逐日比對）。
- [x] 2.2 `MemMonitor` 送出「日期 時間」；`MemOverlay` 時間欄寬含日期。

## 3. 驗證與發布

- [ ] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.185、PR、合併、確認 Release 含 TVReceiver APK。
- [ ] 3.3 實機（使用者）：浮窗顯示「2026/12/23 3:45」，跨午夜換日，網速與名稱位置不變。
