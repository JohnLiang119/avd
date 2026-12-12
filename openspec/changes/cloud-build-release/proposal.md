## Why

目前 APK 與 MSI 只能在使用者的 Windows 電腦上以 `all.ps1` 編譯、再以 `release_avd.ps1` 上傳至 GitHub Releases，
沒開電腦就無法發版。使用者希望改成：在手機上（F8 的 Termux 內 Claude Code，或 Claude App 的雲端工作階段）
改完程式、推送標籤後，由雲端完成編譯與發布，手機只負責下載 APK 並以 `adb install` 裝到電視或手機本身。

手機本身不適合編譯：Google 官方的 `aapt2` 等編譯工具只有 x86 版、F8 為 ARM；proot 的檔案存取開銷使 Gradle 慢上數倍；
Gradle 常駐程序吃 2–4 GB 記憶體，易被系統清除。雲端（GitHub Actions）沒有上述問題，且公開 repo 不計費。

### 修訂（2026-12-12）：改為「合併到 main 即發布」，不設測試版

實際上線後發現，Claude 的雲端工作階段**只能寫入自己的 `claude/*` 開發分支**，推送標籤、寫入 main、建立 Release
都會被拒（HTTP 403）；這是雲端工作階段本身的限制，使用者登入或授權也無法解除。原設計「推送標籤即發布」
因此每次都得由使用者自己打標籤。使用者決定：

- **觸發改為合併到 main**：Claude 在開發分支改完、進版、驗證後開 PR；使用者在 GitHub 按一次「合併」，
  雲端即自動編譯、建立標籤與正式 Release。標籤改由工作流程建立，使用者不必再打標籤。
- **不設測試版**：改完就進版正式發布，每次都是一筆新的發布紀錄。

## What Changes

- **新增 GitHub Actions 工作流程** `.github/workflows/release.yml`：
  - **觸發**：推送（合併）到 main 時，若 `package.json` 的版號還沒有對應的標籤 `v<版號>`，即編譯並發布；
    版號沒變（例如只改文件）則略過，不編譯也不發布。另提供手動觸發（`workflow_dispatch`），只編譯、
    把安裝檔存成 Actions 產物，不發布。
  - **版號檢查**：`package.json` 的版號必須與 `package-lock.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml`、
    `src-tauri/Cargo.lock`、`android/app/build.gradle`（`versionName`）一致，不一致即中止，不產生任何 Release。
  - **Android 工作**（Ubuntu）：`npm ci` → `npm test` → `npm run build` → `npx cap sync android` →
    `gradlew assembleDebug`（沿用本機做法，以 repo 內 `release.keystore` 簽章）→ 產出 `AVD_<版號>_arm64-v8a.apk`。
  - **Windows 工作**（Windows）：`npm ci` → `npm run tauri:build`（sidecar 在版控內已是 UPX 壓縮版）→
    產出 `AVD_<版號>_x64_zh-TW.msi`。
  - **發布工作**：APK 與 MSI **都成功**才建立標籤 `v<版號>`（指向合併後的 commit）與 GitHub Release
    （標題 `v<版號> 官方發布`，內文取自合併的 PR 標題，沒有 PR 時取 commit 標題），附件命名與現行完全相同；
    同名 Release 已存在時覆蓋附件（與 `release_avd.ps1` 行為一致）。
- **新增進版腳本** `scripts/bump-version.mjs`：`node scripts/bump-version.mjs 1.0.145` 一次更新現行進版 commit 會改的
  6 個檔案（`package.json`、`package-lock.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml`、
  `src-tauri/Cargo.lock`、`android/app/build.gradle` 的 `versionName` 與 `versionCode`+1），避免在手機上手改漏改。
- 本機 `all.ps1` 與 `release_avd.ps1` **保留不動**，作為雲端故障時的備援。

## Capabilities

### New Capabilities
- `cloud-build-release`: 推送版本標籤後，於雲端自動編譯 Android APK 與 Windows MSI 並發布至 GitHub Releases。

### Modified Capabilities
<!-- 無：既有 release-automation（本機一鍵發布腳本）規格不變，兩條發布路徑並存。 -->

## Impact

- 新增：`.github/workflows/release.yml`、`scripts/bump-version.mjs`。
- 修正：`package-lock.json` 補上缺漏的 `@emnapi/runtime`（原 lock 與 `package.json` 不同步，雲端 `npm ci` 會直接失敗）。
- 不修改 App 程式碼、原生端（Java / Rust）、簽章設定與 App 內自動更新邏輯。
- 費用：公開 repo 的 GitHub Actions 免費、不限時數。
- 時間：首次發布約 20–30 分鐘（Windows 端 Rust 全量編譯最久），之後有快取約 10–15 分鐘。

## 非目標 (Non-goals)

- 不更換簽章金鑰、不改為 `assembleRelease`（見 design.md D2、R1）。
- 不新增其他 CPU 架構或 universal APK。
- 不做 iOS 版本。
- 不自動安裝到裝置；安裝仍由手機端 `adb install` 執行。

## 風險 (Risks)

- **R1 簽章金鑰已公開**：`android/app/release.keystore` 與其密碼本來就在公開 repo 中，任何人都能簽出
  可覆蓋安裝 AVD 的 APK。這是既有問題，本 change 不會讓它更糟；但若要處理，換金鑰會使所有已安裝的裝置
  必須先解除安裝再重裝。建議另開 change 由使用者決定，不在本次範圍。
- **R2 推送工作流程檔需要權限**：GitHub 對 `.github/workflows/` 的變更要求額外的 `workflow` 權限，
  雲端工作階段推送時可能被拒；若被拒，需由使用者在電腦上推送一次。
- **R3 雲端產物與本機產物位元不同**：簽章相同即可覆蓋安裝，需先以測試標籤實測「雲端 APK 覆蓋安裝本機版」成功。
- **R4 雲端工作階段無法寫入 main 與標籤**（已實際發生，見「修訂」）：改由使用者合併 PR 觸發，標籤由工作流程以
  `GITHUB_TOKEN` 建立。以 `GITHUB_TOKEN` 建立的標籤不會再觸發其他工作流程，不會重複發布。
- **R5 與本機發布腳本同時發布**：若在電腦上以 `publish_all.ps1` 發布（它也會推送 main 並建立 Release），
  雲端也會為同一版編譯一次；後完成的一方以「覆蓋附件」更新同一個 Release，兩邊簽章相同，結果仍正確，只是多編一次。
