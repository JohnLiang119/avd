## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `MemLogic`：`TOP_COUNT` 12、`panelPercent`（<1%）、可用與交換區行加比例（JUnit，含 12 筆 JSON < 4096）。
- [x] 2.2 `ReceiverActivity`：左欄依樣板寬度、3 × 4 明細（名稱／MB／百分比）、標題小字、行高與內距。
- [x] 2.3 `ReceiverActivity`：縮字檢查改為繪製前一次算到位、跳過中間繪製、logcat 記錄倍率。
- [x] 2.4 PSS 檢查：程式碼審查可見時保留的物件與快取，結論寫在 design.md D5。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯 tvreceiver、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版 v1.0.176、PR、合併、確認 Release 含 APK 與 MSI。
  （run 50979760030 編譯通過；PR #33 合併；Release v1.0.176 含 AVD APK、MSI、TVReceiver_1.0.176.apk 104,181 位元組。）
- [ ] 3.3 實機（使用者）：force-stop 後 12 秒截圖文字完整、沒有大片空白；3 × 4 明細含 MB 與百分比；
  百分比驗算誤差 ≤ 1；左欄比例與 AVDMEM01 一致；top ≤ 12 筆；置中各行不動；PSS；串流不受影響。
  - 2026-12-22 實機（MiTV-MSSP3、density 2）：版面、百分比、AVDMEM01 一致、離開畫面無 avd-mem-top、無錯誤 log 皆通過；
    字級倍率 0.85（區塊上緣 842 px、置中文字底 827 px）。
  - PSS 可見 +9.6 MB 未通過：.apk mmap +8.5 MB、Native Heap +1.7 MB、Graphics 0。原因與處理見 tv-memory-label-release。
  - 串流、黃／紅狀態、「<1%」實機尚未測。
