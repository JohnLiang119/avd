## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `CamStream`：協定 3、AUDIO_CONFIG／AUDIO 編解碼與 JUnit。
- [x] 2.2 手機：`ScreenAudioCapture`、`HotspotCameraLink` 送聲音、`ScreenMirrorService` 連線時擷取、前景服務類型、Plugin 錄音權限。
- [x] 2.3 電視：`AudioPlayer`、`ReceiverSession` 接聲音、交握 `audio: true`。
- [x] 2.4 前端：狀態列顯示「電視無聲」原因（vitest）。

## 3. 發布流程

- [x] 3.1 本機：`testDebugUnitTest`、`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
- [ ] 3.3 實機：微信視頻號與其他 App 的聲音、影音延遲、手機音量是否影響電視聲音、電視中斷與恢復。
