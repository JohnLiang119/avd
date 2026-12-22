## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `CleanLogic`：觸發判斷、oom／audio／notification 解析、保護清單、候選挑選、log 與明細文字（JUnit）。
- [x] 2.2 `AutoCleaner`：收集資訊、killBackgroundProcesses、等 3 秒讀 MemAvailable。
- [x] 2.3 `MemMonitor`：紅燈持續時間、觸發、adb 開關接收器、JSON、明細資料。
- [x] 2.4 `ReceiverActivity`：明細一行；`MemLogic` JSON `autoClean`；Manifest 權限。

## 3. 驗證與發布

- [ ] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.182、PR、合併、確認 Release 含 TVReceiver APK。
- [ ] 3.3 實機（使用者）：
  - 紅燈 30 秒觸發、最多 3 個、不在保護清單；3 秒後回升。
  - 前景與保護 App 存活、Prime 鍵仍有效。
  - 冷卻 120 秒；串流中略過；關閉開關不動作；PSS。
