## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `WatchNotifyLogic`：電視判斷、文字（JUnit）。
- [x] 2.2 `WatchNotify`、`WatchNotifyReceiver`、`WatchNotifyPlugin`；Manifest、MainActivity。
- [x] 2.3 鬧鐘、車機呼叫點。
- [x] 2.4 前端 `watchNotify.ts`（Vitest）；`App.vue` 設定區塊、下載與新片呼叫點、同步電視位址。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、`npm test`、`vue-tsc`、`npm run build`。
  - `WatchNotifyLogicTest` 11 個通過；Vitest `watchNotify.spec.ts` 9 個。
  - npm test 628 個通過；vue-tsc、build 通過。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 APK。
  - 開發分支 run 51519917909 成功。
  - 期間 main 已由別處發布到 v1.0.187；合併 main 後重跑 run 51520696126，APK、MSI、`:app:testDebugUnitTest` 皆成功。
  - 版號改為 1.0.188；PR #43 合併，main run 51521285585 成功。
  - Release v1.0.188 含 AVD APK、MSI、TVReceiver、PrimeKey。
  - APK 內含 `WatchNotifyReceiver`（Manifest）與 `WatchNotifyPlugin`、`WatchNotifyLogic`（dex）。
- [ ] 3.3 實機（使用者）：小米運動健康開啟 AVD 後，測試通知、下載完成、鬧鐘、車機、電視紅燈都能在手錶看到。
