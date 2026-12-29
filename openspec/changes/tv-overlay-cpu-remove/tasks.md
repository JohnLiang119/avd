# 任務

## 1. 規格
- [x] 1.1 撰寫 proposal 與 REMOVED 規格 delta。

## 2. 程式
- [x] 2.1 `MemOverlay`、`MemMonitor` 還原為無 CPU 欄的版本。
- [x] 2.2 刪除 `CpuUsage`、`CpuSampler`、`CpuUsageTest`。

## 3. 驗證與發佈
- [x] 3.1 本機：TVReceiver JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
  - TVReceiver JUnit 90 個通過（CPU 測試已移除）；npm test 632 個通過；vue-tsc、build 通過。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 TVReceiver APK。
  - 開發分支 run 52566776207 成功；進版 1.0.200，PR #48 合併，main run 52567771983 成功。
  - Release v1.0.200 含 TVReceiver_1.0.200.apk（141,929 bytes，較 v1.0.199 縮小）；dex 已無 CpuSampler/CpuUsage 符號。
