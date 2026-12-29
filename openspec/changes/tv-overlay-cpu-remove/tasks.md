# 任務

## 1. 規格
- [x] 1.1 撰寫 proposal 與 REMOVED 規格 delta。

## 2. 程式
- [x] 2.1 `MemOverlay`、`MemMonitor` 還原為無 CPU 欄的版本。
- [x] 2.2 刪除 `CpuUsage`、`CpuSampler`、`CpuUsageTest`。

## 3. 驗證與發佈
- [ ] 3.1 本機：TVReceiver JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 TVReceiver APK。
