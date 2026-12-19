## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 原生端（Java）

- [x] 2.1 `LiveCameraLogic`：方向換算、螢幕描述、檔名、計時文字（純函式）與 JUnit。
- [x] 2.2 `LiveCameraActivity`：CameraX 預覽／錄影、Presentation、DisplayListener、方向感測、常亮、權限、按鈕與狀態文字。
- [x] 2.3 `LiveCameraPlugin`（open）；`MainActivity` 註冊；`AndroidManifest.xml`（CAMERA、相機非必要、Activity）；`build.gradle`（CameraX、media3 對齊）。

## 3. 前端

- [x] 3.1 `src/services/liveCamera.ts` 與 vitest。
- [x] 3.2 `src/App.vue`：網址列旁「鏡頭」入口；畫面關閉後若錄影檔清單開著就重新整理。

## 4. 驗證與發布

- [x] 4.1 `release.yml` 加跑 `testDebugUnitTest`。
- [x] 4.2 本機：`testDebugUnitTest`（191 項）＋`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`；lint 無新增錯誤。
- [ ] 4.2b 模擬第二螢幕（overlay_display_devices）：本雲端環境沒有 KVM，無法執行模擬器，未測。
- [x] 4.3 雲端 workflow_dispatch：單元測試與 assembleDebug、MSI 編譯成功。
- [ ] 4.4 進版、PR、合併、確認 Release。
- [ ] 4.5 實機：投屏連上後電視只顯示鏡頭畫面；橫拿填滿、直拿正且留黑邊；錄影方向；電視中斷時錄影不中斷；錄影檔出現在清單並可播放、投放；權限拒絕不閃退。
