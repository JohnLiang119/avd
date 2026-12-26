## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic.overlayWeekday`、`overlayDateTime`。JUnit：
  - 2026/12/25 為五、2026/12/27 為日、2027/01/01 為五。
  - 午夜前後的邊界、1970 年以前。
  - 1900～2200 每天與 java.time 比對。
- [x] 2.2 `MemMonitor` 改用 `overlayDateTime`；`MemOverlay` 日期與時間欄加寬。

## 3. 驗證與發布

- [ ] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 TVReceiver APK。
- [ ] 3.3 實機（使用者）：浮窗顯示「2026/12/25(五) 8:43」，其他欄位與圓點位置不變。
