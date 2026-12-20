## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `CamStream.fitWithin` 與 JUnit。
- [x] 2.2 `HotspotCameraLink.startScreenEncoder`／`releaseEncoder`。
- [x] 2.3 `ScreenMirrorService`（MediaProjection、VirtualDisplay 只建一次、轉向與內容大小、通知「停止」）與 `ScreenMirrorPlugin`。
- [x] 2.4 前端 `screenMirror.ts`（vitest）與 App.vue「投螢幕」按鈕、狀態列。

## 3. 發布流程

- [x] 3.1 本機：`testDebugUnitTest`、`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
- [ ] 3.3 實機：微信視頻號、其他 App 的影片；直式與橫式全螢幕；電視中斷與恢復；從通知列停止。
