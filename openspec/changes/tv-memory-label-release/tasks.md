## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格；v1.0.176 實機結果記入 tv-memory-panel-wide。

## 2. 實作

- [x] 2.1 `MemMonitor`：名稱快取未命中計數；`queryTop` 送出結果後若有新載入，兩輪 GC 與 finalization，logcat 記錄。
- [x] 2.2 `MemLogic.panelLabel`：katniss 顯示「Google 助理」（JUnit）。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯 tvreceiver、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版 v1.0.177、PR、合併、確認 Release 含 APK 與 MSI。
  （run 50982611881 編譯通過；PR #34 合併；Release v1.0.177 含 AVD APK、MSI、TVReceiver_1.0.177.apk 104,583 位元組。）
- [ ] 3.3 實機（使用者）：開啟 15 秒後量 PSS（可見 vs 離開後，含 .apk mmap、Native Heap 分類）；
  logcat 有「已釋放」一行；明細顯示「Google 助理」；其餘同 v1.0.176。
