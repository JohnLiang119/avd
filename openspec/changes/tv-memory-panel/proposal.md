## Why

電視（MiTV-MSSP3，1.83 GB RAM，只有遙控器）已有記憶體監控（tv-memory-monitor，v1.0.171），
但綠色時右上角只有一個小點，明細只能從手機以 AVDMEM01 查詢。
使用者希望用遙控器開啟「AVD 鏡頭接收」，就能在等待畫面看到記憶體明細。
另外浮窗的 App 名稱以固定 8 個字截斷，「SmartTube」會被截成「SmartTub」。

## What Changes

- 等待畫面底部新增「記憶體」區塊：
  - 第一欄：「記憶體　充足／偏低／不足」（顏色與分級沿用 MemLogic，含遲滯）、可用／總量、交換區、「更新於 HH:mm:ss」。
  - 第二欄：「吃記憶體前 3 名」（App 名稱，查不到用套件名；中文 14 字內，超過加「…」）。
    查詢中顯示「（查詢中…）」，查不到顯示「（無法取得）」。
  - 第三欄：「最近 60 分鐘」折線圖（自訂 View，500／300 MB 虛線，依每分鐘狀態上色）。
- 資料直接取自程序內的 MemMonitor／MemHistory。只在畫面可見（onResume～onPause）且等待畫面顯示時接收；
  串流開始或離開即取消，不留計時器或執行緒。
- 可見時綠色也查前 3 名：進入時若結果超過 30 秒就立刻查，之後每 30 秒一次，沿用既有 dumpsys 與備援邏輯。
- 名稱截斷改為依顯示寬度（全形 2、半形 1），浮窗與等待畫面共用；浮窗上限寬 16（中文 8 字、英文 16 字母）。

## Non-goals

- 不新增服務、程序、執行緒池、常駐計時器、8765 指令；不寫檔；不改串流中的輪詢（維持 10 秒）。
- 浮窗維持原樣，與區塊並存。

## Impact

- `android/tvreceiver`：
  - `MemLogic`：寬度截斷與區塊文字，含 JUnit。
  - `MemHistory.copyRecent`，含 JUnit。
  - `MemMonitor`：PanelListener，並保存 App 完整名稱。
  - 新增 `MemChartView`。
  - `ReceiverActivity`：新增區塊與生命週期處理。
  - `ReceiverService.memMonitor()`。
