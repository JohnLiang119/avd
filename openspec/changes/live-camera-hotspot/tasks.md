## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 共用與電視端

- [x] 2.1 `android/camstream`：封包格式讀寫、畫面轉正計算（純 Java）與 JUnit。
- [x] 2.2 `android/tvreceiver`：模組設定（同簽章、同版號）、前景服務監聽、開機啟動、全螢幕解碼畫面、等待畫面、紅點。

## 3. 手機端

- [x] 3.1 `HotspotCameraLink`：尋找接收端、連線、H.264 編碼、送出佇列與丟影格。
- [x] 3.2 `LiveCameraActivity`：熱點模式接上預覽、狀態列、斷線改回手機且錄影繼續；`LiveCameraPlugin` 接收電視位址。
- [x] 3.3 前端：開啟鏡頭時傳入上次投放的電視；`pickUpdateAsset` 與 vitest。

## 4. 發布流程

- [x] 4.1 `release.yml`：收集並驗證接收端 APK，Release 建立後再上傳。
- [ ] 4.2 本機：`testDebugUnitTest`、`assembleDebug`（兩個 APK）、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 4.3 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release 含 AVD APK、接收端 APK、MSI。
- [ ] 4.4 實機：電視安裝接收端；手機開「鏡頭」自動連上；延遲；四個方向與前鏡頭；錄影；電視按返回時手機改回、錄影繼續；開機自啟動。
