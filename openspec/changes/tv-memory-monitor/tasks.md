## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作（android/tvreceiver）

- [x] 2.1 `MemLogic`（meminfo 解析、分級與遲滯、dumpsys meminfo／activity oom 前幾名解析、名稱縮短、JSON）與 `MemHistory`（環狀紀錄）＋JUnit（36 項）。
- [x] 2.2 `MemMonitor`：avd-mem 執行緒、5／10／30 秒輪詢、螢幕狀態、dumpsys 執行緒與逾時（meminfo 找不到改用 activity oom）、浮窗權限檢查、防燒屏、JSON 快照。
- [x] 2.3 `MemOverlay`／`BadgeView`：單一軟體繪製 View、綠點與黃紅膠囊、位移。
- [x] 2.4 `ReceiverService`：啟停監控；交握讀 8 位元組分流 AVDCAM01／AVDMEM01（回應後先送 FIN 再關閉）。
- [x] 2.5 `ReceiverActivity`：未授權提示；錄影紅點移到左上角。`AndroidManifest.xml` 權限。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit（純 Java 類別 36 項）、以 Android 框架 jar 編譯 tvreceiver 全部原始碼、`npm test`（615 項）、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功（APK、MSI）；進版 v1.0.171、PR #28 合併；Release v1.0.171 含 AVD APK、MSI 與 TVReceiver_1.0.171.apk（89,127 bytes，比 1.0.170 多約 18 KB）。
- [ ] 3.3 實機（使用者）：授權浮窗與 DUMP、壓測黃紅、遲滯、PSS ≤ 5 MB、AVDMEM01、串流 fps、重開機恢復。
