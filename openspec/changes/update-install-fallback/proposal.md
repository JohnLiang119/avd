## Why

v1.0.145 實機回報：App 內更新下載完成後，對話框停在「下載完成，正在啟動安裝程序...」不動，系統安裝畫面沒有出現在前面，
對話框也沒有任何按鈕可按，只能強制關閉 App。

原因有兩層：

1. 安裝 Intent 已成功送出（否則會走錯誤流程、出現「重試下載」與「瀏覽器下載」），但小米 HyperOS 有時把安裝畫面
   壓在後面或攔下而不提示。
2. 前端在叫起安裝程式之後就再也不更新狀態：`isUpdating` 維持為 true，對話框的按鈕全部隱藏，使用者沒有任何退路。

第 1 點取決於系統，App 無法保證；第 2 點是 App 的缺陷，本 change 修正它。

## What Changes

- Android 叫起系統安裝程式後，對話框改為說明「已開啟系統安裝畫面」，並提供三個按鈕：
  - **重新開啟安裝**：以已下載的 APK 再叫起一次安裝程式，不重新下載。
  - **瀏覽器下載**：開啟 Release 網頁，改從瀏覽器下載安裝（與下載失敗時的備援相同）。
  - **關閉**：關閉對話框，回到 App。
- `UpdateService.downloadAndInstall` 回傳已下載 APK 的路徑，並新增只叫起安裝的方法供「重新開啟安裝」使用。
- Windows 的 MSI 流程不變（安裝程式啟動後 App 本來就會結束）。

## Capabilities

### New Capabilities
<!-- 無 -->

### Modified Capabilities
- `auto-update`: 新增「叫起安裝程式後提供後續操作」需求。

## Impact

- `src/services/UpdateService.ts`、`src/App.vue`（更新對話框）。
- 不修改原生端；不影響下載、重試與 Windows 流程。

## 非目標 (Non-goals)

- 不改用 PackageInstaller session API 或靜默安裝（需要系統權限或改變安裝體驗，另議）。
- 不偵測安裝畫面是否真的出現（Android 沒有可靠的方式得知）。
