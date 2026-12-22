## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `android/primekey` 模組：build.gradle、settings.gradle、AndroidManifest、字串、無障礙設定、圖示與橫幅。
- [x] 2.2 `PressCounter`、`EnabledServices`（JUnit）。
- [x] 2.3 `PrimeKeyService`：只處理 191、單按／雙按、啟動與找不到時的 Toast。
- [x] 2.4 `StatusActivity`：名稱、版號、是否已啟用、說明；獨立程序 `:ui`。
- [x] 2.5 `release.yml` 收集與上傳 PrimeKey；`releaseAssets.pickApkAsset` 排除 PrimeKey（vitest）。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功（含 PrimeKey APK）；進版、PR、合併、確認 Release 含 PrimeKey APK。
  - 2026-12-22：開發分支編譯（run 50995261161）成功，`:primekey:testDebugUnitTest` 有執行、簽章憑證檢查通過；
    PR #35 合併，v1.0.178 Release 含 `PrimeKey_1.0.178.apk`（74,855 bytes）。
  - 檢查發布的 APK：沒有 `lib/`（無原生函式庫）、manifest 沒有 uses-permission；向量圖示另產生了
    Android 7.0 以下用的 PNG。
- [ ] 3.3 實機（使用者）：單按約 0.3 秒後 SmartTube 到前景、雙按 HGTV；logcat 不再出現
  START … com.amazon.amazonvideo.livingroom；連按 5 次不崩潰；待命 PSS < 10 MB；重開機後仍啟用。
