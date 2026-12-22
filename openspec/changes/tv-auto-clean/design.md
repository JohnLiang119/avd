## D1 觸發（監控執行緒 avd-mem，每次記憶體取樣）

- 狀態為紅時記下開始時間（`redSinceMs`），離開紅燈就清掉；紅燈持續時間 = 現在 − 開始時間（取樣間隔 5 秒，約 30–35 秒觸發）。
- `CleanLogic.decide` 依序判斷，第一個不成立的就是結果：
  1. 紅燈未滿 `RED_HOLD_MS` = 30000：等待，不記 log。
  2. 總開關關：記「總開關關閉，略過」。
  3. 螢幕關閉或在螢幕保護程式：記「螢幕關閉，略過」。
     - 螢幕保護程式期間使用者不在看，前景是螢幕保護程式。若那時清理，使用者剛離開的 App 會被當成背景 App 清掉，所以一併略過。
  4. 串流中（`ReceiverService.current() != null`）：記「串流中，略過」。
  5. 距上次開始清理未滿 `CLEAN_COOLDOWN_MS` = 120000：冷卻，不記 log。
  6. 上一輪還沒結束：不動作。
- 略過的 log 只在原因改變時記一次（同一段紅燈不重複）。
- 開始清理時記下開始時間（冷卻從開始算），在一次性執行緒 `avd-mem-clean` 執行，監控執行緒不等待。
- 清理結束後立即重新取樣一次，浮窗與明細馬上反映。

## D2 收集資訊（`AutoCleaner`，avd-mem-clean 執行緒）

- `dumpsys activity oom`：每個程序的 oom 層級、前景標記、程序狀態、程序名稱（`CleanLogic.parseOomStates`）。
  - 閒置程序：層級為 cch／prev／home、前景標記為空白、程序狀態為 HOME／LAST／CAC／CACC／CRE／CEM／NONE。
  - 其他一律視為在做事：
    - fore、vis、prcp（前景服務、播放中的服務）、bkup、hvy、PERS、正在收廣播（RCVR）、看不懂的層級。
    - 執行中的服務（svc、svcb，或快取層級但程序狀態仍為 SVC）也算：
      被殺後系統會依 START_STICKY 自動重啟，釋放不了記憶體，還會反覆重啟。
  - 程序所屬套件以 oom 列的 uid 查 `getPackagesForUid`。
    - 共用 uid 時，只取與程序名稱相符的套件。
    - 系統 uid（< 10000）只用程序名稱。
  - `killBackgroundProcesses` 本身也只會殺 oom 層級 ≥ SERVICE_ADJ 的程序，前景、可見、前景服務一定不受影響。
- UsageStats：
  - `queryEvents`（最近 60 秒的移到前景、移到背景事件）：60 秒內進過前景的 App。
  - `queryAndAggregateUsageStats`（最近 7 天）：最後使用時間，沒有紀錄視為 0（最久沒用）。
  - 沒有任何資料（未授權時會回空集合）時視為取不到。
- 音訊：`dumpsys audio` 的 `AudioPlaybackConfiguration piid:… u/pid:UID/PID state:started` 為播放中的 uid。
  - 沒有 players 段落時，改看 `AudioManager.isMusicActive()`：沒在播就視為沒有播放者；有在播但不知道是誰，視為取不到。
- 常駐通知：`dumpsys notification` 的 `NotificationRecord(… pkg=… flags=0x…)`，
  flags 含 ONGOING_EVENT（0x2）、NO_CLEAR（0x20）、FOREGROUND_SERVICE（0x40）就算常駐。
  - 沒有「Notification List:」視為取不到。
- 任何一項取不到（權限、格式、逾時）：記「取不到…，保守起見不清理」，不殺；冷卻照算，不連續重試。
- 每個 dumpsys 都有 10 秒逾時，最多讀 20000 行，只在清理時執行（紅燈時最多每 2 分鐘一次）。

## D3 候選（`CleanLogic.pick`）

- 以程序所屬套件分組（程序名稱冒號前，不是已安裝套件時去掉最後一段再試，同前幾名）。
- 套件被排除的原因（依序，記在明細 log）：
  1. 絕對不殺清單（`CleanLogic.NEVER_KILL`，前綴比對）＋ `protected_extra`，以及動態保護：
     - 目前的桌面（HOME）、輸入法、啟用中的無障礙服務、螢幕保護程式。
  2. 前景：任何程序為 fore／TOP，或 60 秒內有前景事件。
  3. 系統核心：uid < 10000、FLAG_PERSISTENT、有 PERS 程序、或不是已安裝的 App。
  4. 在做事：任何程序不是閒置程序。
  5. 播放中：App 的 uid 在播放中的 uid 裡。
  6. 常駐通知。
- 其餘依最後使用時間由舊到新排序，取前 3 個，逐一 `killBackgroundProcesses`。
  - 每殺一個前確認仍沒有在串流、監控仍在執行；開始串流就停止。
- 絕對不殺清單即使用者指定的清單（`CleanLogic.NEVER_KILL`，前綴比對），不另加。
  手機遙控、Chromecast 內建等常駐元件執行中的是服務，已由「在做事」排除。
- UsageStats 沒有紀錄的 App（7 天內沒開過畫面，只在背景被叫起）視為最久沒用，排在最前面。

## D4 結果、log 與明細

- 有殺：等 3 秒，重新讀 /proc/meminfo 的 MemAvailable，記：
  - 「自動清理：紅燈持續 NN 秒，可用 XXM → 殺了 A、B、C（依序），3 秒後可用 YYM」，
    後面加「，已回到 ≥ 300M」或「，仍低於 300M，120 秒後再評估」。
- 沒有候選：記「自動清理：紅燈持續 NN 秒，沒有可清的背景 App」。
- 另記一行明細：執行中幾個 App、各原因排除幾個。
- App 以套件名記錄，不查 App 名稱，不載入其他 App 的資源。
- 最近一次結果存在記憶體（不寫檔）：時間、殺了哪些、增加多少 MB。
  - 等待畫面記憶體區塊左欄最下面加一行 13 sp 小字：
    - 有殺時為「上次自動清理：HH:mm 殺 N 個，+XXM」。
    - 沒有候選時為「上次自動清理：HH:mm 沒有可清的 App」。
    - 還沒清理過就不顯示。
  - 左欄寬度把這行的樣板一起算進去（不被截斷）。
- AVDMEM01 在最後加 `"autoClean":{"enabled":true,"lastRunTs":-1,"lastKilled":[],"lastGainMB":0}`；
  其他欄位與順序不變。lastRunTs 為 Unix 秒，沒有清理過為 -1。

## D5 開關（adb）

- SharedPreferences 檔 `auto_clean`：`auto_clean_enabled`（預設 true）、`protected_extra`（字串集合）。
- 監控啟動時以程式註冊接收器（Android 8 起 manifest 收不到這類隱式廣播），動作
  `com.mattpocock.avd.tvreceiver.AUTO_CLEAN`。
  - 只接受持有 `android.permission.DUMP` 的發送者（adb shell 有、一般 App 沒有），避免其他 App 關掉或改清單。
- 參數：
  - `--ez enabled true|false`。
  - `--esa protected_extra a,b`：取代額外清單；`--es protected_extra ""` 清空。
  - 不帶參數只記目前狀態。
- 每次收到都記一行：「自動清理總開關：開／關；額外保護：…（adb）」。

## 風險

- `dumpsys audio`、`dumpsys notification` 的格式依 AOSP 9 原始碼撰寫。
  實機不同時視為取不到，整輪不殺；log 會說明原因，可據此調整。
- Android 14 起 `killBackgroundProcesses` 只能殺自己的程序；本功能針對 Android 9 電視。
