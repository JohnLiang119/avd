## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic`：TOP_COUNT 8、TopEntry 保留 kB、解析不再只取前 3 個程序、`mergeByPackage`、`parentName`、`panelLabel` 不截字（JUnit）。
- [x] 2.2 `MemMonitor`：程序 → 套件解析與合併；移除 `copyHistory`。`MemHistory` 移除 `copyRecent`（與其 JUnit）。
- [x] 2.3 `ReceiverActivity`：兩欄固定寬度版面（權重、單行、…）、2 × 4 明細、下緣 24 dp；刪除 `MemChartView`。
- [x] 2.4 `ReceiverActivity.fitMemPanel`：版面配置後量測，區塊會蓋到置中文字時等比例縮小字級（最小 0.7 倍）。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯 tvreceiver、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版 v1.0.175、PR、合併、確認 Release 含 APK 與 MSI。
  （run 50653008014 編譯通過；PR #32 合併；Release v1.0.175 含 AVD APK、MSI、TVReceiver_1.0.175.apk 102,874 位元組。）
- [ ] 3.3 實機（使用者）：force-stop 後第一次開啟 12 秒截圖文字完整、8 筆明細與 AVDMEM01 一致、同 App 不重複、
  「更新於」每 5 秒、原有各行位置不變、PSS 增加 ≤ 5 MB、串流不受影響。
