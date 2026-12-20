## Why

v1.0.174 在「AVD 鏡頭接收」等待畫面加了記憶體區塊（tv-memory-panel），實機回報三個問題：
- 「最近 60 分鐘」折線圖用處不大，卻佔掉三分之一的空間；「前 3 名」太少。
- force-stop 後第一次開啟時文字被切掉：「充足」只剩「充」、「可用 713 MB」變「可用 713 ME」、
  「交換區 163／199 MB」只剩「交換區 163／」、「SmartTube　135 MB」變「SmartTube　13」、「Google Play 服務」變「Google Play 服」。
  按返回再開（程序還在）就正常。
- 同一個 App 的多個程序（例如 xxx 與 xxx:background）各佔一格，名單容易被同一個 App 佔掉。

## What Changes

- 移除折線圖：拿掉「最近 60 分鐘」標題與 `MemChartView`，以及只給折線圖用的 `MemMonitor.copyHistory`、`MemHistory.copyRecent`。
  每分鐘紀錄與 AVDMEM01 的 history 照舊。
- 區塊改為兩欄：
  - 左欄（約 40%）：狀態、可用／總量、交換區、更新於（內容不變）。
  - 右欄（約 60%）：「吃記憶體明細」，最多 8 筆，2 欄 × 4 列。依 MB 由大到小，先由上到下填左欄、再填右欄；
    名稱靠左、MB 靠右，名稱超出欄寬才由 TextView 以「…」截斷（依實際繪製寬度，不用固定字數）。
- 修正第一次開啟文字被切：
  - 區塊寬度改為固定（MATCH_PARENT 扣左右邊距），兩欄以權重分配、每行單行加「…」。
  - 文字更新時不需重新量測欄寬。
- 同一個 App 的程序合併成一筆、MB 相加：
  - `xxx:yyy` 取冒號前。
  - `com.google.android.gms.persistent` 這類以點延伸的程序名稱，往前找已安裝的套件。
- 筆數 3 → 8：AVDMEM01 的 `top` 最多 8 筆（格式不變，名稱為合併後的套件名）。浮窗仍顯示前 2 名。
- 區塊下緣距螢幕底 24 dp（原 16 dp）。

## Non-goals

- 不新增服務、程序、執行緒池、常駐計時器；不寫檔。
- 不改 8765 其他指令與串流行為。
- 不動右上角浮窗：黃／紅時仍會為浮窗查前幾名，與 v1.0.171 相同。
- 串流開始時區塊停止更新的行為不變。

## Impact

- `android/tvreceiver`：
  - `MemLogic`：TOP_COUNT 改為 8、程序合併、`panelLabel` 不再截字，含 JUnit。
  - `MemMonitor`：合併、程序 → 套件解析，並移除 copyHistory。
  - `MemHistory`：移除 copyRecent。
  - `ReceiverActivity`：兩欄版面。
  - 刪除 `MemChartView`。
