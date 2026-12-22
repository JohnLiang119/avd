## Why

小米電視 MiTV-MSSP3（Android 9、32 位元、1.83 GB）遙控器上的 Prime Video 鍵（keyCode 191）由系統
`com.xiaomi.android.tvsetup.partnercustomizer` 處理，固定去開已停用的 Amazon Prime Video，按了沒反應。
目前用 Button Mapper（flar2.homebutton）攔截，想改用自己的小 App：不依賴 Google Play、不連網、沒有第三方函式庫。

## What Changes

- 新增 Android 模組 `android/primekey`，App「Prime 鍵對應」，套件名 `com.mattpocock.primekey`：
  - 純 Java、沒有原生函式庫與第三方依賴；minSdk 21、targetSdk 28（使用者指定，只在電視側載）。
  - 版號與簽章與 AVD 相同（版號由 `app/build.gradle` 讀取，進版腳本不必改）。
- 無障礙服務 `PrimeKeyService`：
  - 只過濾按鍵（`flagRequestFilterKeyEvents`），不讀取視窗內容、不收無障礙事件。
  - 只處理 keyCode 191，DOWN／長按重複／UP 全部吃掉，系統就不會去開 Amazon；其他鍵一律放行。
  - 單按（放開後 300 ms 內沒有第二下）開 SmartTube；雙按開 HGTV。
  - 目標 App 沒裝或被停用時以 Toast 顯示「找不到 App：…」，不崩潰。
- 極簡的電視桌面入口 `StatusActivity`：App 名稱、版號、無障礙服務是否已啟用、「單按 → SmartTube　雙按 → HGTV」。
  放在獨立程序 `:ui`，看過狀態後不會讓常駐的服務程序變大。
- 雲端發布：Release 附上 `PrimeKey_<版號>.apk`（與 TVReceiver 一樣在建立 Release 之後才上傳）；
  手機的更新檢查與分享 QR code 不會選到它。

## Non-goals

- 不做設定頁、不讓使用者改對應的 App 或等待時間（`DOUBLE_PRESS_MS` 是常數）。
- 不判斷前景是否已是目標 App（以電視桌面相同的啟動方式，已在執行的 App 會直接回到前景）。
- 不需要任何權限（沒有 INTERNET），不加開機廣播：無障礙服務由系統在開機後自動連線。

## Impact

- 新增 `android/primekey`；`android/settings.gradle` 加入模組。
- `.github/workflows/release.yml`：收集與上傳 PrimeKey APK。
- `src/services/releaseAssets.ts`：手機挑選 APK 時排除 PrimeKey（含 vitest）。
