## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 手機：編碼器幀率上限（60／4K 30）。
- [x] 2.2 手機：聲音時間戳改用 AudioRecord 單調時鐘。
- [x] 2.3 電視：AudioPlayer 聲音時鐘與緩衝量；ReceiverSession 依時鐘顯示或丟格；同步與丟格 log。
- [x] 2.4 手機靜音：Service 靜音與還原、Plugin `setMutePhone` 與啟動還原、前端開關（vitest）。
- [x] 2.5 電視等待畫面版號、服務版本 log。

## 3. 發布流程

- [x] 3.1 本機：`testDebugUnitTest`、`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
- [ ] 3.3 實機（使用者）：送出 ≤ 60 fps、「丟格 佇列滿」5 分鐘 < 5 次、同步 ±100 ms 連續 5 分鐘、
  手機靜音開／關、強制關閉後音量還原、電視等待畫面版號。
