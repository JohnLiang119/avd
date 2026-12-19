## Why

電視（小米 MiTV-MSSP3，Android 9、32 位元、總記憶體 1.83 GB、無觸控）用一陣子後 MemAvailable 從約 1000 MB 掉到約 400 MB，
使用者看不出「現在記憶體夠不夠」，也無法事後查看何時變少、被誰吃掉。
MemFree 只有約 49 MB 並不代表不夠，判斷要看 MemAvailable。

「AVD 鏡頭接收」（TVReceiver）已是前景服務、開機自動啟動、8765 埠常駐監聽，常駐約 26 MB PSS，
把監控併進同一個程序，不必再裝 App、也不新增程序。

## What Changes

- `ReceiverService` 內新增記憶體監控（第一版只監控，不做任何關閉 App 的動作）：
  - 每 5 秒讀 `/proc/meminfo`（MemTotal、MemAvailable、SwapTotal、SwapFree），以固定緩衝區讀檔、不產生垃圾；
    另取 `ActivityManager.getMemoryInfo()` 的 lowMemory 與 threshold。
  - 影像串流中降為每 10 秒；螢幕關閉或螢幕保護程式時降為每 30 秒。
  - 狀態分級：綠 ≥ 500 MB、黃 300～500 MB、紅 < 300 MB；變差立即切換，好轉要多 30 MB 且目前狀態已維持 10 秒才切回。
- 右上角浮窗（`SYSTEM_ALERT_WINDOW`，`TYPE_APPLICATION_OVERLAY`）：
  - 綠：直徑 12 dp 的半透明小圓點；黃／紅：小膠囊「可用 425M」，有權限時加一行前幾名（如「HGTV 118M　Netflix 115M」）。
  - 不可聚焦、不攔截按鍵；只有一個視圖，狀態改變時更新文字與顏色；每 10 分鐘位移 ±4 dp 防燒屏。
  - 沒有浮窗權限時不顯示、不閃退，監控與記錄照常；`ReceiverActivity` 等待畫面顯示 adb 授權指令。
- 黃／紅時（選用，需 adb 授權 `DUMP`）：每 30 秒以上執行一次 `dumpsys meminfo`，取「Total PSS by process」前 3 名 App，結果快取；
  meminfo 服務被 SELinux 擋住時改用 `dumpsys activity oom` 的 lastPss。失敗或沒權限就只顯示可用量。串流中不執行。
- 記錄：記憶體內環狀紀錄，每分鐘一筆（時間、該分鐘最低 MemAvailable、最差狀態），上限 1500 筆（約 25 小時），不寫檔。
- 擴充 8765 埠交握：送 `AVDMEM01` 回一行 JSON（可用量、總量、swap、狀態、前幾名、最近 60 分鐘紀錄）後關閉連線；
  與 `AVDCAM01` 共用同一個 ServerSocket，以開頭 8 位元組分辨，影像串流不受影響。
- 鏡頭畫面的錄影紅點由右上角移到左上角，避免與記憶體浮窗重疊。

## Non-goals（第一版不做）

- 不關閉、不清除任何 App 的資料或快取，不呼叫 `killBackgroundProcesses`。
- 不新增常駐程序、不新增 Service；不使用通知（電視沒有通知欄）。
- 不為 DRM 影片圖層或螢幕保護程式蓋住浮窗另外處理。
- 不寫入檔案；重開機或程序重啟後紀錄從頭開始。

## Impact

- `android/tvreceiver`：新增 `MemLogic`、`MemHistory`（純 Java，JUnit）、`MemMonitor`、`MemOverlay`；
  修改 `ReceiverService`（啟停監控、交握分流）、`ReceiverActivity`（授權提示、錄影紅點位置）、`AndroidManifest.xml`
  （`SYSTEM_ALERT_WINDOW`、`DUMP`、`PACKAGE_USAGE_STATS`）。
- 手機版 AVD 與 `CamStream` 協定不變；APK 仍為純 Java，預估增加 < 20 KB。
