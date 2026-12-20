## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic` 寬度截斷與區塊文字、`MemHistory.copyRecent`（JUnit）。
- [x] 2.2 `MemMonitor` PanelListener、可見時查前 3 名、App 完整名稱。
- [x] 2.3 `MemChartView` 折線圖。
- [x] 2.4 `ReceiverActivity` 記憶體區塊與生命週期；`ReceiverService.memMonitor()`。

## 3. 發布流程

- [x] 3.1 本機：`testDebugUnitTest`、`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
- [ ] 3.3 實機（使用者）：數字與 AVDMEM01 一致、前 3 名 35 秒內出現、「更新於」每 5 秒、離開後停止、
  壓力下狀態與顏色、PSS 增加 ≤ 5 MB、原有各行位置不變、串流不受影響。
