## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `WatchNotifyLogic`：電視判斷、文字（JUnit）。
- [x] 2.2 `WatchNotify`、`WatchNotifyReceiver`、`WatchNotifyPlugin`；Manifest、MainActivity。
- [x] 2.3 鬧鐘、車機呼叫點。
- [x] 2.4 前端 `watchNotify.ts`（Vitest）；`App.vue` 設定區塊、下載與新片呼叫點、同步電視位址。

## 3. 驗證與發布

- [ ] 3.1 本機：JUnit、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.186、PR、合併、確認 Release 含 APK。
- [ ] 3.3 實機（使用者）：小米運動健康開啟 AVD 後，測試通知、下載完成、鬧鐘、車機、電視紅燈都能在手錶看到。
