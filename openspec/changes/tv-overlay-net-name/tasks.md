## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `NetSpeed.cleanSsid`、`NetSpeed.connectionName`（JUnit）。
- [x] 2.2 `MemMonitor`：每 5 秒讀連線名稱、改變時記 log；Manifest 加 ACCESS_WIFI_STATE。
- [x] 2.3 `MemOverlay`：名稱欄（最寬 160 dp、截斷）、時間改為貼著名稱。

## 3. 驗證與發布

- [ ] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.183、PR、合併、確認 Release 含 TVReceiver APK。
- [ ] 3.3 實機（使用者）：
  - Wi-Fi 顯示 SSID、有線顯示「有線網路」、拔線或關 Wi-Fi 顯示「未連線」。
  - 換網路 5 秒內更新；長名稱截斷；圓點與網速位置不變。
