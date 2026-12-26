## D1 星期計算（MemLogic）

- **`overlayWeekday(wallMs, offsetMs)`**：
  - `days = floorDiv(wallMs + offsetMs, 86_400_000)`，1970-01-01 為星期四。
  - 回傳 `"日一二三四五六".charAt(floorMod(days + 4, 7))`。
  - 與 `overlayDate` 用同一個 `days`，因此換日時日期與星期一定一起變；負的時間（1970 年以前）也正確。
  - 不配置 Calendar（minSdk 21 沒有 java.time）。
- **`overlayDateTime(wallMs, offsetMs)`**：組成「2026/12/25(五) 8:43」。`MemMonitor` 每秒取樣時呼叫。

## D2 版面（MemOverlay）

- **欄寬**：`clockWidth` 加上「(」「)」與七個星期字中最寬者的寬度，`speedLeft` 與視窗寬度隨之增加。
- **位置不變**：浮窗以右上角為錨點（`Gravity.TOP | Gravity.RIGHT`），加寬只往左延伸。
  - 名稱、訊號強度、網速、圓點與右緣的距離不變。
  - 時間照舊靠右貼著名稱。
