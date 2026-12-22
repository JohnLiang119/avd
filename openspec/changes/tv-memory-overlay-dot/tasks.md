## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic`：圓點顏色與大小（`overlayDotColor`、`alertDotPx`）、`TOP_JSON_WAIT_MS`；移除浮窗文字工具與常數。
- [x] 2.2 `MemOverlay`：只畫圓點、視窗固定大小、綠點位置不變。
- [x] 2.3 `MemMonitor`：浮窗只在狀態改變時更新；取樣時只在等待畫面可見才查；AVDMEM01 黃／紅時觸發並等待；log 加觸發來源。
- [x] 2.4 JUnit：圓點顏色、大小、移除的工具。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.179、PR、合併、確認 Release 含 TVReceiver APK。
  - 2026-12-22：開發分支編譯（run 51002065373）成功，`:tvreceiver:testDebugUnitTest` 有執行；
    PR #36 合併，v1.0.179 Release 含 `TVReceiver_1.0.179.apk`（103,077 bytes，v1.0.178 為 104,581）。
- [ ] 3.3 實機（使用者）：
  - 黃、紅時右上角只有純色圓點，沒有文字。
  - 綠→黃→紅→綠的切換時機與之前一致。
  - AVDMEM01 格式不變，top[] 有資料。
  - 等待畫面明細不變。
  - 浮窗不再觸發 dumpsys（logcat 只見「觸發：等待畫面／AVDMEM01」）。
  - 待命 PSS 不高於 v1.0.178。
