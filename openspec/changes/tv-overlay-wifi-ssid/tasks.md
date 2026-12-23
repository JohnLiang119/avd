## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `NetSpeed.parseDumpsysWifiSsid`（JUnit）。
- [x] 2.2 `MemMonitor`：讀取順序、依網路快取、一次性 dumpsys wifi、來源與原因 log。
- [x] 2.3 Manifest：ACCESS_COARSE_LOCATION、ACCESS_FINE_LOCATION、ACCESS_BACKGROUND_LOCATION。

## 3. 驗證與發布

- [ ] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.184、PR、合併、確認 Release 含 TVReceiver APK。
- [ ] 3.3 實機（使用者）：浮窗顯示 F8；log「浮窗連線名稱：F8（WIFI，dumpsys wifi）」。
