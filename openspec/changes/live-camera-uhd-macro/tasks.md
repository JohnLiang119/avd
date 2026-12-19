## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 4K 錄影：Recorder UHD、能力檢查、`reconcileUseCases`、預覽 4K 失敗時只退回送電視的畫面。
- [x] 2.2 微距：列出後鏡頭與規格、`pickMacroLens`（JUnit）、實體鏡頭綁定、微距自動對焦、失敗退回。

## 3. 發布流程

- [x] 3.1 本機：`testDebugUnitTest`、`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 AVD APK、接收端 APK、MSI。
- [ ] 3.3 實機：4K 錄影檔解析度；4K 錄影＋送電視；微距按鈕顯示的鏡頭清單與近拍效果。
