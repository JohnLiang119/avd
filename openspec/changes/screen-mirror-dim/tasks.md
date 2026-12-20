## 1. 規格

- [x] 1.1 proposal.md、delta 規格。

## 2. 實作

- [x] 2.1 `PhoneDimmer`（調暗、常亮鎖、可靠還原）、`ScreenMirrorService` 與 Plugin 串接、Manifest 權限。
- [x] 2.2 前端開關、狀態文字與偏好（vitest）。

## 3. 發布流程

- [x] 3.1 本機：`testDebugUnitTest`、`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
- [ ] 3.3 實機：授權流程、調暗與還原、自己調亮度後不蓋回、強制關閉後還原。
