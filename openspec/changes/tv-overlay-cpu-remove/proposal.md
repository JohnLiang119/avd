# 移除浮窗 CPU 使用率欄位

## Why
v1.0.199 在浮窗加了整機 CPU 使用率欄，依序嘗試 `/proc/stat`、`dumpsys cpuinfo`、核心閒置統計三個來源。
在實機（小米 MiTV-MSSP3，Android 9）實測，三個來源全部失敗：

- `/proc/stat`：被 SELinux 擋（`proc_stat`，一般 App 不得讀）。
- `dumpsys cpuinfo`：找不到服務（`cpuinfo_service` 屬 `system_api_service`，與 `meminfo` 同類，一般 App 不得取用），DUMP 權限也無效。
- 核心閒置統計：這台機器沒有 `/sys/devices/system/cpu/cpu0/cpuidle` 目錄。
- 另查 `/proc/loadavg` 被拒、系統無 `android.permission.DEVICE_STATS`。

因此浮窗上 CPU 欄永遠不顯示，程式形同無效。

唯一能拿到整機 CPU 的途徑是在 App 內建 adb 用戶端，連本機 `service.adb.tcp.port=5555`，
走 adbd（`shell` 權限網域讀得到 `/proc/stat`）。但評估後認為不值得做進正式發佈的電視 App：

1. 要內建一整套 adb 用戶端（金鑰、簽章、協定、長連線），程式龐大且脆弱，只為浮窗一個數字，投報比低。
2. 等於讓這支 App 具備對本機下 shell 指令的能力，攻擊面明顯變大，易被資安掃描判為可疑。
3. 依賴 `service.adb.tcp.port`，此屬性非持久，重開機通常會清掉、5555 關閉，導致 CPU 欄時好時壞。
4. 5555 開著本身是風險（同網段其他裝置也連得到），不宜讓 App 依賴它。

使用者決定移除 CPU 欄。

## What Changes
- 浮窗移除 CPU 使用率欄，改回「日期(星期) 時間 名稱 訊號強度 網速 圓點」。
- 刪除 `CpuUsage`、`CpuSampler` 與其單元測試。
- 保留 v1.0.199 已釋出的事實於變更紀錄；此版後不再顯示 CPU。

## Impact
- 受影響規格：tv-overlay-cpu（移除）。
- 受影響程式：`MemOverlay`、`MemMonitor`、`CpuUsage`、`CpuSampler`、`CpuUsageTest`。
