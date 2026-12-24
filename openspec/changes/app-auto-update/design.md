## D1 共用原始碼

- `android/appupdate/src/main/java/com/mattpocock/avd/appupdate/`，以 `java.srcDirs +=` 加進 app 與 tvreceiver。
  做法與 camstream 相同，不另開 Gradle 模組。
- **`UpdateLogic`**：純邏輯，JUnit 放在 app 的 test（app 有 org.json 測試依賴）。
  - 版本比較：逐段比數字。
  - 解析 `releases/latest`：tag、title、assets（name、browser_download_url、size）。
  - 附件依前綴挑選：`AVD_`、`TVReceiver_`、`PrimeKey_`，結尾 `.apk`。
  - 「取消後重試」的退避判斷。
- **`UpdateHttp`**：
  - 查詢帶 `User-Agent`、`Accept`、`If-None-Match`。
    - 回 304 時沿用上次存下的 JSON。
    - GitHub 的 304 不計入未驗證的每小時 60 次上限。
  - 下載先寫 `.part`，大小與 API 的 size 相符才改名；可被取消。
- **`ApkInstaller`**：建立 PackageInstaller 工作階段，寫入 APK，以 PendingIntent 接收結果。
  - Android 12 以上且要求免確認時設 `USER_ACTION_NOT_REQUIRED`。
  - 結果 PendingIntent 在 Android 12 以上須為 MUTABLE，系統才能放入結果欄位。
  - 安裝前以 `getPackageArchiveInfo` 確認套件名稱相同、versionCode 較新。

## D2 手機背景更新（AppUpdate）

- **排程**：JobScheduler 週期工作，15 分鐘、需不計量網路、persisted（重開機後保留）。
  - 「背景自動更新」關閉時取消。
  - App 啟動（外掛載入）、開機、更新後都重新登錄。
- **一次檢查**（JobService 的背景執行緒，可被系統中止）：
  1. 條件式查詢。失敗時只更新「上次檢查」說明。
  2. 不比目前版本新：刪掉快取的舊 APK，結束。
  3. 下載 `AVD_*.apk` 到 `cacheDir/appupdate/`（已下載且大小相符就沿用），然後驗證。
  4. 不閒置時記「已下載，等 App 閒置時安裝」，下次再試。
  5. 閒置時記下 `installingVersion` 並提交安裝（免確認）。
     - 同一版已在等使用者點通知時，6 小時內不重複提交。
- **閒置**：同時滿足才安裝。
  - `ActivityManager.getMyMemoryState` 的 importance 大於 `IMPORTANCE_VISIBLE`：沒有可見畫面，也沒有前景服務（前景服務是 125）。
  - `KeepAliveService.runningTasks == 0`。
  - `AlarmManager.getNextAlarmClock()` 不在 15 分鐘內（早報鬧鐘用 setAlarmClock）。
- **安裝結果**（`AppUpdateReceiver`）：
  - **需要使用者確認**：
    - 前景（「立即更新」）直接開啟確認畫面。
    - 背景發通知「AVD vX 已下載，點一下安裝」，點了開確認畫面。
  - **失敗**：
    - 前景退回 `ACTION_VIEW` 系統安裝畫面（原本的做法）。
    - 背景發通知「自動更新失敗，點一下手動安裝」。
    - 使用者取消不發通知。
  - **成功**：本程序會被系統結束，由新版的 `MY_PACKAGE_REPLACED` 處理。
    - 若 `installingVersion` 等於目前版本，發「AVD 已更新到 vX，點一下開啟」，並清掉快取。
- **通知**：頻道「App 更新」，重要性 DEFAULT。小米運動健康會一併轉送到手錶。
- **設定**：SharedPreferences `app_update`。
  - `autoUpdate`：預設 true。
  - `etag`、`releaseJson`：條件式查詢用。
  - `lastCheck`：設定頁的一行說明。
  - `installingVersion`、`pendingNotifiedAt`：安裝進度。

## D3 手機前景

- **`installApk`**：改呼叫 `AppUpdate.installInteractive`，以 PackageInstaller 安裝（Android 12 以上免確認）。
  - 建立工作階段失敗時，直接退回原本的 `ACTION_VIEW`。
  - 回傳 `{ success: true }` 不變，前端流程不必改。
- **切回 App**（`appStateChange` isActive）：沿用「開啟 App 時檢查更新」開關，一分鐘內最多一次。
  - 對話框已開或下載中時不查。
  - 按過「稍後再說」的版本，本次開啟期間不再跳出。

## D4 電視（TvUpdater）

- **排程**：`ReceiverService` 建立時啟動，獨立 HandlerThread `avd-update`。
  - 第一次在 2 分鐘後，之後每 10 分鐘。
  - adb 廣播 `CHECK_UPDATE`（DUMP 權限）立即檢查。
- **一次檢查**：
  1. 條件式查詢，判斷 TVReceiver 自己、PrimeKey（已安裝才算）是否較舊。
  2. 下載需要的 APK 到 `cacheDir/appupdate/` 並驗證。
  3. 是否跳出安裝畫面：
     - 條件：螢幕亮著、不在螢幕保護（`MemMonitor`）、沒有投放、沒有安裝在進行中、不在退避期。
     - 條件不符時下一次（10 分鐘後）再試。
  4. 依序提交：先 PrimeKey，PrimeKey 成功後再 TVReceiver。
- **結果**（`UpdateStatusReceiver` 轉交 `TvUpdater`）：
  - **需要確認**：`startActivity` 開系統安裝畫面。Android 9 允許背景開畫面；接收端有浮窗權限，新版系統亦可。
  - **成功**：繼續下一個。
  - **使用者取消**：同一版 6 小時內不再跳出。
  - **其他失敗**：1 小時後再試。
- **Log**：「自動更新：…」系列，方便 logcat 追蹤。
- **權限**：需要「允許安裝未知應用程式」。
  - 未允許時，系統畫面會引導到設定開啟一次。
  - 也可用 adb：`appops set com.mattpocock.avd.tvreceiver REQUEST_INSTALL_PACKAGES allow`。
