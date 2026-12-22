## D1 模組與建置

- `android/primekey`，`com.android.application`，namespace／applicationId 為 `com.mattpocock.primekey`。
- minSdk 21、targetSdk 28、compileSdk 與其他模組相同；Java 17 原始碼由 D8 轉為 dex，Android 9 可執行。
- 沒有 `dependencies`（只有 JUnit 測試）；沒有 Kotlin、沒有 AndroidX、沒有 .so，32 位元電視沒有 ABI 問題。
- 版號、簽章同 TVReceiver：讀 `app/build.gradle`，以 `app/release.keystore` 簽章；CI 以 assembleDebug 產出。
- lint 關閉 `MissingLeanbackSupport`、`ExpiredTargetSdkVersion`、`OldTargetApi`（只在電視側載，不上架）。

## D2 按鍵處理（PrimeKeyService）

- `accessibility_service_config.xml`：
  - `accessibilityFlags="flagRequestFilterKeyEvents"`、`canRequestFilterKeyEvents="true"`、
    `canRetrieveWindowContent="false"`，不設 `accessibilityEventTypes`（不收任何無障礙事件）。
  - description 為繁體中文。
- `onKeyEvent`：
  - keyCode 不是 191 → `false`（放行）。
  - 191 → 一律 `true`（DOWN、長按重複、UP 都吃掉）；只在 `ACTION_UP` 且不是取消時計數。
- 計數（`PressCounter`，純 Java、可單元測試）：
  - 第一次放開 → 等待，`Handler.postDelayed(判定, DOUBLE_PRESS_MS)`；`DOUBLE_PRESS_MS = 300`。
  - 等待中再放開 → 取消計時、立即雙按。
  - 計時到仍只有一次 → 單按。
  - 判定後歸零；雙按後的第三下是新一輪的第一下（連按 5 下＝雙按、雙按、單按）。
- 啟動以 `Handler.post` 排到下一輪，`onKeyEvent` 立刻回傳，不讓系統等待按鍵結果。
- 服務解除綁定或結束時移除計時。

## D3 啟動 App

- Intent：`ACTION_MAIN` + `CATEGORY_LEANBACK_LAUNCHER` + 指定元件，
  `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED`（與電視桌面相同）：
  App 已在執行且是從桌面開的，會直接回到前景，不會再開一次啟動畫面。
  - 單按：`org.smarttube.stable/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity`（SmartTube）
  - 雙按：`com.hgtv.star/com.hgtv.star.LaunchActivity`（HGTV）
- 指定元件找不到（`ActivityNotFoundException`／`SecurityException`）時，改用該套件的桌面啟動 Intent
  （`getLeanbackLaunchIntentForPackage`，其次 `getLaunchIntentForPackage`），以防 App 改了啟動 Activity 名稱。
- 仍找不到（沒裝或被停用）→ Toast「找不到 App：SmartTube（org.smarttube.stable）」，不崩潰。
- 每次動作在 logcat（標籤 PrimeKey）記一行，方便以 adb 驗證。

## D4 桌面入口（StatusActivity）

- `LEANBACK_LAUNCHER`（另含 `LAUNCHER`），程式碼建立版面，沒有 XML 版面與 AndroidX。
- 顯示：App 名稱、版號（「v1.0.178（版本碼 215）」）、無障礙服務是否已啟用、「單按 → SmartTube　雙按 → HGTV」。
  未啟用時多一行提示到無障礙設定開啟。
- 是否已啟用：讀 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`，以「:」分隔，
  比對 `com.mattpocock.primekey/com.mattpocock.primekey.PrimeKeyService` 或簡寫 `com.mattpocock.primekey/.PrimeKeyService`
  （`EnabledServices`，純 Java、可單元測試）；回到畫面（onResume）時重新讀取。
- `android:process=":ui"`：畫面在獨立程序，常駐的無障礙服務程序不載入任何畫面，待命記憶體較低。

## D5 記憶體與穩定

- 服務程序只有一個 Handler、一個計數器與幾個字串常數，沒有執行緒、計時器（除 300 ms 的一次性判定）、快取。
- 不需要開機廣播：`enabled_accessibility_services` 是系統設定，開機後系統自動連線服務；更新 App 也保留。
- 沒有會丟出未處理例外的路徑：啟動失敗都捕捉並以 Toast 呈現。

## D6 發布

- `release.yml`：
  - 把 `android/primekey/build/outputs/apk/debug/primekey-debug.apk` 複製為 `dist/PrimeKey_<版號>.apk`，
    一起經過簽章憑證檢查。
  - 建立 Release 時與 TVReceiver 一樣先只附 AVD 安裝檔與 MSI，建立後再上傳 TVReceiver 與 PrimeKey
    （舊版手機 App 的更新檢查取第一個 .apk）。
- `releaseAssets.pickApkAsset`：名稱含 `primekey` 的 APK 與 `receiver` 一樣排除。
