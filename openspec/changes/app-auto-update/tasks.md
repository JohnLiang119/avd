## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 共用 `UpdateLogic`（JUnit）、`UpdateHttp`、`ApkInstaller`；app、tvreceiver 加入原始碼目錄。
- [x] 2.2 手機：`AppUpdate`、`AppUpdateJobService`、`AppUpdateReceiver`、`AppUpdatePlugin`；`installApk` 改用 PackageInstaller；Manifest。
- [x] 2.3 電視：`TvUpdater`、`UpdateStatusReceiver`；`ReceiverService`、`MemMonitor`；Manifest。
- [x] 2.4 前端：`appUpdate.ts`（Vitest）；`App.vue` 開關、切回檢查、「稍後再說」。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、`npm test`、`vue-tsc`、`npm run build`。
  - `UpdateLogicTest` 7 個通過；TVReceiver 全模組含共用程式編譯通過，既有 85 個測試通過。
  - Vitest `appUpdate.spec.ts` 5 個；npm test 632 個通過；vue-tsc、build 通過。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
  - 開發分支 run 51568284357：APK、MSI、`:app:testDebugUnitTest`、`:tvreceiver:testDebugUnitTest` 成功。
  - 進版 1.0.196，PR #44 合併，main run 51569097571 成功。
  - Release v1.0.196 含 AVD APK、MSI、TVReceiver、PrimeKey。
  - APK 檢查：AVD 含 `UPDATE_PACKAGES_WITHOUT_USER_ACTION` 與工作服務；TVReceiver 含 `REQUEST_INSTALL_PACKAGES` 與 `TvUpdater`。
- [ ] 3.3 實機（使用者）：手機閒置時自動更新並收到「已更新」通知；電視跳出安裝畫面、按遙控器即完成。
