## Context

- 電視：小米 MiTV-MSSP3，Android 9（API 28），32 位元，1.83 GB，只有遙控器。
- 「AVD 鏡頭接收」已是前景服務（`ReceiverService`），開機與 App 更新後自動啟動，8765 埠常駐監聽，常駐約 26 MB PSS。
- 目標：監控本身多吃不超過 5 MB PSS、連續執行不持續增長；影像解碼優先於監控。

## Decisions

### D1 併入 ReceiverService，一條低優先權執行緒
- `ReceiverService.onCreate` 建立 `MemMonitor` 並啟動，`onDestroy` 停止；不新增 Service、不新增程序。
- 取樣在 `HandlerThread("avd-mem", THREAD_PRIORITY_BACKGROUND)` 執行，用 `postDelayed` 排下一次；浮窗只在主執行緒操作。
- 分級、解析、環狀紀錄、JSON 組字放在純 Java 的 `MemLogic`、`MemHistory`（不引用 android.*），以 JUnit 測試。

### D2 取樣不產生垃圾
- `/proc/meminfo` 以 `RandomAccessFile` 開一次常駐，每次 `seek(0)` 後讀進固定 4 KiB 的 `byte[]`，逐位元組比對欄位名稱、解析數字，
  結果寫進固定的 `long[4]`（kB）。讀取失敗才關檔重開。沒有 MemAvailable（舊核心）時改用 `MemoryInfo.availMem`。
- `ActivityManager.getMemoryInfo()` 重複使用同一個 `MemoryInfo`，取 lowMemory 與 threshold 當輔助（只回報，不參與分級）。
- 綠色時可用量變動不更新畫面；只有「狀態、黃紅時的 MB 數、前幾名文字」改變才通知主執行緒，字串只在改變時才建立。

### D3 輪詢間隔
| 情況 | 間隔 |
|---|---|
| 一般 | 5 秒 |
| 影像串流中（`ReceiverService.current() != null`） | 10 秒 |
| 螢幕關閉（`ACTION_SCREEN_OFF`）或螢幕保護程式（`ACTION_DREAMING_STARTED`） | 30 秒 |

- 以動態註冊的 BroadcastReceiver（在監控執行緒上回呼）追蹤螢幕狀態；初始值取 `PowerManager.isInteractive()`。
- 螢幕亮起或螢幕保護結束時立即取樣一次。串流開始時沿用已排好的下一次（≤ 5 秒），不會因串流而加快。

### D4 狀態分級與遲滯
- 門檻為常數：`YELLOW_BELOW_MB = 500`、`RED_BELOW_MB = 300`、`RECOVER_MARGIN_MB = 30`、`MIN_HOLD_MS = 10_000`。
- 第一筆直接依門檻定級。
- 變差（綠→黃、黃→紅、綠→紅）：立即切換，讓壓力在一次輪詢內（≤ 5 秒）就顯示出來。
- 好轉：以「可用量 − 30 MB」重新定級，比目前好、且目前狀態已維持 ≥ 10 秒才切換（可一次跳到該級，例如紅→綠需 ≥ 530 MB）。
  因此在 300 或 500 附近 ±30 MB 內擺動不會閃爍。
- 時間用 `SystemClock.elapsedRealtime()`，不受校時影響。

### D5 浮窗：一個自訂 View、軟體繪製
- 型別 API 26+ 用 `TYPE_APPLICATION_OVERLAY`，舊版用 `TYPE_PHONE`；旗標 `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | FLAG_LAYOUT_NO_LIMITS`，
  `PixelFormat.TRANSLUCENT`，`Gravity.TOP | Gravity.RIGHT`，內縮 24 dp，大小 WRAP_CONTENT。
- `MemBadgeView`（自訂 View＋Canvas）：綠＝12 dp 綠點（alpha 0.5）；黃／紅＝圓角膠囊，第一行「可用 425M」20 sp，
  有前幾名時第二行 15 sp 顯示前 2 名（JSON 給 3 名）。黃底黑字、紅底白字，底色 alpha 約 0.85。
  內容改變時 `requestLayout()`＋`invalidate()`，視窗隨內容調整大小；全程只 `addView` 一次。
- **關閉硬體加速**：服務程序平常沒有任何視窗，若浮窗走硬體加速會初始化 RenderThread 與 EGL，
  在電視 GPU 上可能就吃掉數 MB。`WindowManagerGlobal.addView` 依 View 的 Context 的 `ApplicationInfo` 決定是否加上
  `FLAG_HARDWARE_ACCELERATED`，因此用一個只把該旗標清掉的 `ContextWrapper` 建立 View，浮窗改用軟體繪製
  （鏡頭畫面的 TextureView 仍需硬體加速，不能整個 App 關掉）。掛上後在 logcat 記錄 `isHardwareAccelerated()` 供實機確認。
- 防燒屏：每 10 分鐘依固定順序在 ±4 dp 內換位置（`updateViewLayout`），不用亂數。螢幕關閉時不動。
- 鏡頭畫面原本的錄影紅點在右上角，與浮窗重疊，移到左上角。

### D6 浮窗權限
- 每次取樣時，浮窗尚未掛上才檢查 `Settings.canDrawOverlays()`（API 23 以下視為有）；變成可用時在主執行緒掛上。
  因此 adb 授權後不必重開 App，下一次取樣（≤ 5 秒）就會出現。
- 掛上失敗（例外）只記 log，60 秒後再試；監控與紀錄不受影響。
- `ReceiverActivity` 等待畫面在沒權限時多一行：
  「記憶體浮窗未授權，請執行：adb shell appops set com.mattpocock.avd.tvreceiver SYSTEM_ALERT_WINDOW allow」，於 `onResume` 更新。

### D7 前幾名（選用）
- Android 9 第三方 App 看不到別的程序的記憶體，改執行 `/system/bin/dumpsys meminfo`；
  dump 要求 `DUMP` 與 `PACKAGE_USAGE_STATS`（`DumpUtils.checkDumpAndUsageStatsPermission`），兩者都是 development 權限，
  Manifest 宣告後以 `adb shell pm grant` 授權。
- **備援**：`meminfo` 服務在 SELinux 屬 `system_api_service`，一般 App（untrusted_app）多半連找都找不到，
  dumpsys 會印「Can't find service: meminfo」。此時改執行 `dumpsys activity oom`（`activity` 服務 App 找得到，同樣要求上述權限），
  取每個程序標題列（`Proc # 0: … 4567:com.hgtv.star/u0a50 (…)`）之後的 `lastPss=118MB`，依大小排序取前 3 名。
  `lastPss` 是系統定期量測的值（不會觸發重新量測，比 meminfo 省很多，但可能是幾分鐘前的）。
  找不到 meminfo 一次之後，該程序存活期間直接用備援。JSON 的 `topSource` 標示來源（`meminfo`／`oom`）。
- 執行條件：狀態黃／紅、非串流中、螢幕亮著、距離上次執行 ≥ 30 秒、`DUMP` 已授權、上一次已結束。
  在一次性的執行緒 `avd-mem-top` 執行，監控執行緒不等待；超過 10 秒強制結束。
- 只讀到「Total PSS by process:」段落結束為止，取前 3 名；略過 `system`（system_server）與原生程序
  （名稱以 `/` 開頭或不含 `.`），因為使用者無法處理它們；`com.foo:bar` 這類子程序照原名列出。
- 輸出含「Permission Denial」或兩種都解析不到時，結果為空、只記一次 log，10 分鐘後再試；畫面上不顯示錯誤。
- 浮窗上的名稱用 `PackageManager` 的 App 名稱（API 28 沒有套件可見性限制），最多 8 個字，結果快取；查不到用套件名最後一段。
- 前幾名結果超過 5 分鐘就不再顯示在浮窗上（JSON 照給，附 `topAge` 秒數）。

### D8 環狀紀錄
- `MemHistory`：`long[] minute`、`short[] avail`、`byte[] level` 三個固定陣列，容量 1500。
- 每次取樣：若與最新一筆同一分鐘，更新為「較低的可用量、較差的狀態」；否則新增一筆（滿了覆蓋最舊的）。
  因此每分鐘一筆、保留該分鐘最壞的情況；螢幕關閉（30 秒取樣）時仍每分鐘有紀錄。
- 讀寫以 `synchronized` 保護（交握執行緒會讀）。

### D9 8765 埠交握分流
- `handshake` 先讀開頭 8 位元組：
  - `AVDCAM01`：原本流程（回 hello、建立 `ReceiverSession`、開畫面），不變。
  - `AVDMEM01`：回一行 JSON 後關閉連線；不動目前的影像連線、不開畫面。
  - 其他：關閉。
- JSON（數值單位 MB，時間為 Unix 秒）：
  ```
  {"avail":425,"total":1831,"swapTotal":512,"swapUsed":120,"state":"yellow","lowMemory":false,"threshold":216,
   "top":[["com.hgtv.star",118],["com.netflix.ninja",115]],"topAge":12,"topStatus":"ok","topSource":"oom",
   "poll":5,"overlay":true,"dump":true,"ts":1734567890,"history":[[1734564300,430],...]}
  ```
  `top` 沒有資料時為 `[]`、`topAge` 為 -1、`topSource` 為 null；
  `topStatus`：`noPermission`（未授權 DUMP）、`notRun`（尚未遇到黃／紅）、`ok`、`denied`、`serviceMissing`、`parseError`、`error`；
  `poll` 是目前輪詢秒數（驗證串流中為 10）；`overlay`、`dump` 是權限狀態；
  `history` 只回最近 60 分鐘（每筆為該分鐘開始的時間、該分鐘最低可用量）。
- 純 Java 以 `StringBuilder` 組字（`org.json` 在 JVM 單元測試不可用）。

## Risks

- 浮窗與 DRM 影片圖層、螢幕保護程式的上下關係只能實機觀察，不特別處理。
- `dumpsys meminfo` 本身會讓 system_server 花 1～3 秒計算所有程序的 PSS；僅在黃／紅、非串流、≥ 30 秒一次時執行
  （多半因 SELinux 不能用，改走較省的 `activity oom`）。
- `activity oom` 的輸出格式依 AOSP 9 原始碼撰寫，實機若不同，前幾名會是空的（`topStatus` 為 `parseError`），不影響其他功能。
- 小米電視若限制自啟動，開機後需手動開一次 App（既有限制，live-camera-hotspot D6）。
- 本雲端環境沒有 Android SDK，原生部分以雲端 `workflow_dispatch` 編譯與實機驗收為準。
