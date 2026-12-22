## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic.overlayClock`（JUnit：午夜、中午、下午、時區偏移、負偏移）。
- [x] 2.2 `MemMonitor`：網速取樣時一併算時間，變了才通知。
- [x] 2.3 `MemOverlay`：時間欄（固定寬、靠右）、視窗變寬、圓點位置不變。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.181、PR、合併、確認 Release 含 TVReceiver APK。
- [ ] 3.3 實機（使用者）：時間正確（12 小時制）、整分時 1 秒內更新、網速與圓點位置不動。
