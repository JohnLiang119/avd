## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 共用與電視端

- [x] 2.1 `camstream`：協定版本、送出時間欄位、尺寸解析、統計字串、位元率與 JUnit。
- [x] 2.2 `tvreceiver`：交握回報 maxDecode／decoder／proto；接收與解碼分離、1 MiB 緩衝；統計、IDR、錯誤 log。

## 3. 手機端

- [x] 3.1 `HotspotCameraLink`：讀 maxDecode／proto、帶送出時間、回報實際尺寸與每秒影格數、編碼器失敗回報。
- [x] 3.2 `LiveCameraActivity`：1080p／4K 切換鈕、明確的預覽解析度、手機能力檢查與自動退回、狀態列。

## 4. 發布流程

- [x] 4.1 本機：`testDebugUnitTest`、`assembleDebug`、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 4.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 AVD APK、接收端 APK、MSI。
- [ ] 4.3 實機：電視 log 的解碼器與統計；手機切 4K 後狀態列與電視 fps_out、延遲。
