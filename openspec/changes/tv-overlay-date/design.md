## D1 日期計算（MemLogic.overlayDate）

- `(wallMs + offsetMs)` 取整天數，以 civil-from-days 演算法換成西元年月日，回傳「yyyy/MM/dd」。
  - 只用整數運算，不配置 Calendar 或 java.time（minSdk 21 沒有 java.time）。
- 時區位移同時間：`TimeZone.getDefault().getOffset(wall)`，每次重新讀，系統改時區後也正確。

## D2 送出與版面

- `netTick` 每秒算出「日期 時間」整串，與原本一樣只在內容改變時通知主執行緒。
  - 一分鐘最多重畫一次；網速改變時本來就會重畫。
- 浮窗把整串當成時間欄，靠右貼著連線名稱（沒有名稱時貼著網速）。
- 時間欄最大寬度＝12 個最寬數字＋兩個「/」＋一個空白＋「:」，涵蓋「8888/88/88 88:88」。
- 視窗寬度建立時算好，之後不變。
