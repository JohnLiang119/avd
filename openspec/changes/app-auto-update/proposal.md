## Why

使用者經常主動改版，希望改版後裝置自己偵測並更新，不必每次手動操作。現況有兩個缺口：
- 手機 AVD 只在開啟 App 時檢查一次，而且一定要在系統安裝畫面按「更新」。
- 電視的 TVReceiver、PrimeKey 只能接電腦用 adb 安裝。

## What Changes

- **手機 AVD：背景自動更新**（Android，新增開關「背景自動更新」，預設開）
  - **檢查**：每 15 分鐘（Android 背景排程的最短間隔），只在 Wi-Fi 等不計量網路檢查並下載。
    - 以 GitHub 的條件式查詢（ETag）詢問最新 Release；沒變時回 304，不消耗 GitHub 次數。
  - **安裝時機**：App 閒置時直接安裝。閒置＝沒有畫面在前景、沒有前景服務在跑（下載、鬧鐘、投放、錄影、投螢幕、車機連線），
    且 15 分鐘內沒有鬧鐘要響。
  - **免按**：Android 12 以上以 PackageInstaller 「更新自己」，不跳確認畫面。
  - **系統要求確認時**（小米安全掃描、Android 11 以下、未允許安裝未知應用程式）：發通知「新版已下載，點一下安裝」。
  - **安裝完成**：新版啟動時發通知「AVD 已更新到 vX，點一下開啟」。
- **手機 AVD：前景更新也免按**
  - 「立即更新」改用同一套安裝方式：Android 12 以上直接裝好，不再跳系統確認畫面。
  - 安裝失敗時退回原本的系統安裝畫面。
  - 「開啟 App 時檢查更新」也在**切回 App** 時檢查（一分鐘內最多一次）。
    - 同一版按過「稍後再說」，這次開啟期間不再跳出。
- **電視：TVReceiver 自動更新自己與 PrimeKey**
  - 每 10 分鐘檢查一次（電視插電，系統不會延後），有新版就下載 TVReceiver、PrimeKey（只在已安裝 PrimeKey 時）。
  - 等電視亮著、不在螢幕保護、沒有手機在投放時，跳出系統安裝畫面，用遙控器按「安裝」。
    - 先裝 PrimeKey，再裝 TVReceiver（裝 TVReceiver 時接收端會重新啟動，開機接收器會把服務叫回來）。
  - 按「取消」後同一版 6 小時內不再跳出。
  - adb 可立即觸發：`am broadcast -a com.mattpocock.avd.tvreceiver.CHECK_UPDATE`（需要 DUMP 權限）。

## 時效

- 從 Release 出現開始算（合併後雲端編譯約 10 分鐘）：
  - 手機打開或切回 AVD：立即檢查，Wi-Fi 下載約半分鐘，按「立即更新」後免確認，約 1 分鐘。
  - 手機在背景、螢幕亮著或充電中：最慢約 15～20 分鐘。
  - 手機休眠（螢幕關、沒充電）：系統省電會延後到維護時段；AVD 已設為「不做電池最佳化」時延後較少。
  - 電視：最慢約 10 分鐘，之後等遙控器按一下。
- 不用推播（Firebase）：部分裝置沒有 Google Play 服務，而且需要另外架設伺服器。

## Non-goals

- Windows 版不改（使用者未選）。
- 不在行動網路下自動下載（一個 APK 約 65 MB）。
- 電視（Android 9）系統不允許免確認安裝，仍需按一次遙控器。

## Impact

- **新增共用原始碼** `android/appupdate`（app 與 tvreceiver 共用）：
  - `UpdateLogic`：純邏輯，解析 Release、比版本、挑附件（JUnit）。
  - `UpdateHttp`：條件式查詢、下載。
  - `ApkInstaller`：PackageInstaller 安裝。
- **`android/app`**：
  - 新增 `AppUpdate`、`AppUpdateJobService`、`AppUpdateReceiver`、`AppUpdatePlugin`。
  - `YoutubeDlPlugin.installApk` 改用 PackageInstaller，失敗退回原本的安裝畫面。
  - Manifest：`UPDATE_PACKAGES_WITHOUT_USER_ACTION`、工作服務、接收器。
- **`android/tvreceiver`**：
  - 新增 `TvUpdater`、`UpdateStatusReceiver`。
  - `ReceiverService` 啟動更新檢查；`MemMonitor` 提供螢幕保護狀態。
  - Manifest：`REQUEST_INSTALL_PACKAGES`。
- **前端**：
  - `src/services/appUpdate.ts`（Vitest）。
  - `App.vue`：設定開關、切回 App 時檢查、「稍後再說」記住版本。
- **版本**：patch +1。
