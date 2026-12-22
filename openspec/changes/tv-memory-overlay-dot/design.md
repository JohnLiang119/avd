## D1 浮窗只畫圓點

- 綠：直徑 12 dp，`0x8022C55E`（與現行相同）。
- 黃：`0x80FACC15`；紅：`0x80DC2626`。色相與原膠囊底色相同，透明度改成與綠點相同的 0.5。
- 黃／紅直徑為綠點的 1.2 倍（`MemLogic.alertDotPx`，density 2 時 24 px → 29 px）：
  - 比原膠囊（20 sp 一行字加上下 6 dp，至少約 35 dp 高）小很多。
  - 不會比原本的綠點多遮住多少畫面。
- 視窗固定為黃／紅圓點的大小，所有圓點都畫在視窗中心：
  - 視窗往外移半個差距：`lp.x = dp(內縮 + 位移) − (大 − 小) / 2`。綠點的圓心與現行完全相同（誤差 < 0.5 px）。
  - 狀態改變只 `invalidate()`，不 `requestLayout()`，視窗大小不變，不必 `updateViewLayout`。
- 不再有文字 Paint 與字串；`show(level)` 只收狀態。
- 監控執行緒只在狀態改變時通知主執行緒：可用量變動、前幾名更新都不再觸發浮窗更新。
- 防燒屏位移、軟體繪製、權限處理不變。

## D2 前幾名只在有人要看時查

- 取樣時：只在等待畫面可見時查。原本的「或狀態黃／紅」移除，浮窗不再觸發查詢。
- AVDMEM01（交握執行緒，每個連線各一條）：
  - 狀態黃／紅時嘗試開始一次查詢。條件與原本相同：非串流中、螢幕亮著、距上次 ≥ 30 秒、
    不在失敗後 10 分鐘內、已授權 DUMP、沒有正在進行的查詢。
  - 有查詢在進行（這次開始的，或等待畫面觸發的）時，最多等 `TOP_JSON_WAIT_MS` = 3 秒，
    讓這次回應帶新結果；逾時照舊回快取。
  - 綠燈不因 AVDMEM01 而查（與原本一樣，綠燈只有等待畫面可見才查）。
  - 因此任何時候的查詢次數都不會比 v1.0.178 多：
    - 原本黃／紅時無論有沒有人看，都每 30 秒查一次。
    - 現在只有等待畫面可見，或有人送 AVDMEM01 時才查。
- 兩個觸發點共用 `startTopQuery`：
  - `topRunning` 以 CAS 保證同時只有一個查詢。
  - `lastTopStartMs` 改為 volatile（兩條執行緒都會讀寫；最壞只是兩邊同時判斷可以查，CAS 只會讓一邊成功）。
- `queryTop` 結束時 `notifyAll`，等待的交握執行緒醒來。
- logcat：「記憶體前幾名（oom，觸發：等待畫面，…）」或「（…，觸發：AVDMEM01，…）」。
- `topStatus` 的 `notRun` 意思改為「尚未查詢過」，值與格式不變。

## D3 移除浮窗專用程式

- `MemLogic`：
  - 移除 `shortLabel`、`topLine`、`availLine`、`truncateByWidth`、`displayWidth`、`charWidth`。
  - 移除常數 `OVERLAY_TOP_COUNT`、`TOP_SHOW_MAX_AGE_MS`、`LABEL_MAX_WIDTH`，以及對應的 JUnit。
- `MemMonitor.Top`：移除浮窗第二行 `line`，也不再為浮窗算短名稱。
- 等待畫面用的 `panelLabel`、`TOP_COUNT` = 12、AVDMEM01 的 `names` 不變。

## 風險

- AVDMEM01 在黃／紅、快取過期時，回應會晚約一次 dumpsys 的時間（上限 3 秒）。
  每個連線有自己的執行緒，不會擋住影像連線。
