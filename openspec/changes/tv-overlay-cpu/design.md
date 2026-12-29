## D1 Android 9 一般 App 讀得到什麼（查 AOSP 9 SELinux 政策）

依 `system/sepolicy`（Android 9）：

| 來源 | SELinux 類型 | 一般 App（untrusted_app） |
|---|---|---|
| `/proc/stat` | `proc_stat` | 擋（`dontaudit untrusted_app_all proc_stat:file read`） |
| `/proc/uptime` | `proc_uptime` | 擋（同上） |
| `/proc/loadavg` | `proc_loadavg` | 沒有允許規則 |
| `cpuinfo` 服務 | `cpuinfo_service`（`system_api_service`） | 找不到服務；App 只能找 `app_api_service` |
| `/sys/devices/system/cpu/**` | `sysfs_devices_system_cpu` | 可讀（`r_dir_file(domain, sysfs_devices_system_cpu)`） |

- `cpuinfo` 與 `meminfo` 是同一類服務。`dumpsys meminfo` 在 tv-memory-monitor D7 已預期會印
  「Can't find service」，`dumpsys cpuinfo` 預期相同。廠商政策可能不同，所以仍然嘗試。
- 即使找得到服務，`cpuinfo` 的 dump 還要求 `DUMP` 與 `PACKAGE_USAGE_STATS`
  （`DumpUtils.checkDumpAndUsageStatsPermission`）。

## D2 來源選擇（CpuSampler，只在監控執行緒呼叫）

- **順序**：`/proc/stat` → `dumpsys cpuinfo` → 核心閒置統計。第一個可用的就固定使用。
- **失效**：使用中的來源讀取失敗時，下一次輪詢重新選擇。
- **都不能用**：不顯示，5 分鐘後重新嘗試一次（授權後不必重開服務）。
- **log**：只在來源改變時記一行，例如
  - 「浮窗 CPU：來源 /proc/stat」
  - 「浮窗 CPU：來源 核心閒置統計（4 核心；/proc/stat 讀不到；dumpsys cpuinfo：找不到 cpuinfo 服務）」
  - 「浮窗 CPU：讀不到，不顯示（…各來源的原因…）」
- **取樣重新開始**（螢幕重新亮起等）：清掉基準值，等下一次相減才顯示，避免把螢幕關閉期間算進去。
- **輪詢間隔保護**：距離上次取樣不到 4 秒的呼叫直接回傳上次的值（名稱查詢完成時會多觸發一次輪詢）。

## D3 `dumpsys cpuinfo`

- **執行**：在一次性執行緒 `avd-mem-cpu` 執行 `/system/bin/dumpsys cpuinfo`，同時只有一個；超過 10 秒強制結束。
  監控執行緒不等待，下一次輪詢取用結果；第一次結果回來時通知監控執行緒立刻更新。
- **解析**：
  - 「Can't find service」「Permission Denial」：這個來源不可用，記下原因，改試下一個。
  - 「CPU usage from 250183ms to 12453ms ago」：取樣區間的起訖。
  - 最後一個「% TOTAL:」行行首的數字（例如 `23%`、`3.4%`），四捨五入成整數。
    TOTAL 以所有核心的總時間為分母，本來就是 0～100%。
- **不是即時值**：系統（ActivityManagerService）只在下列時機取樣，TOTAL 是最近兩次取樣之間的平均：
  - 有程序啟動時（兩次至少隔 5 秒）。
  - 每 5 分鐘的耗電檢查。
  - 每 30 分鐘的電池統計。
  因此區間可能長達數分鐘，而且可能是幾分鐘前的。區間結束超過 10 分鐘就不顯示。
- **負擔**：每 5 秒啟動一次 dumpsys 程序，約數十毫秒 CPU 時間。

## D4 核心閒置統計

- **資料**：每個核心每個閒置狀態的 `time`（累計閒置微秒）與 `usage`（進入次數）。
- **計算**：某核心在區間內的使用率＝1 −（閒置時間增量 ÷ 區間長度），限制在 0～1；整機＝各核心平均。
- **區間**：每 5 秒取樣一次，以最近 10 秒（兩個取樣前）計算，第二次取樣時先用 5 秒。
  - 核心的閒置時間要等「離開閒置」才入帳，跨過取樣點的那一段會晚一拍；用 10 秒區間把這個誤差減半。
- **只計入確認過的核心**：計數曾經在觀察期間增加過的核心才計入。
  - 計數從未變動的核心（統計沒有運作、或長期離線）無法分辨全忙或全睡，排除在平均之外。
  - 已確認的核心若整個區間都沒有進入閒置，視為全忙。
- **讀不到**：沒有 `cpuidle` 目錄（核心沒有啟用），或沒有任何核心確認過 → 不顯示。
- **負擔**：每 5 秒讀十幾個很小的 sysfs 檔案，不啟動程序。
- **限制**：這是估計值，沒有實機驗證過；與 `/proc/stat` 的定義略有不同（不含離線核心、入帳時間差）。

## D5 `/proc/stat`

- 讀第一行 `cpu  user nice system idle iowait irq softirq steal …`。
- 忙碌＝總計 − idle − iowait；使用率＝忙碌增量 ÷ 總計增量（5 秒區間）。

## D6 顯示（MemOverlay）

- **欄位**：由網速左緣往左依序為 CPU、訊號強度、名稱、時間。
  - CPU 欄固定寬度＝兩個空白＋「CPU 」＋「100%」的寬度；數字靠右，位數改變時其他欄位不動。
  - CPU 不顯示時不佔位置，其他欄位照舊貼著網速。
- **顏色**：數字 0～60 綠、61～85 黃、86～100 紅（與訊號強度同一組顏色）；「CPU」白字；描邊不變。
- **重畫**：`setStatus` 多一個整數，內容改變才重畫。
