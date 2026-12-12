## Context

現行發版流程（皆在使用者的 Windows 電腦）：

1. 進版 commit（`chore: 版本進版至 vX`）改 6 個檔案的版號。
2. `all.ps1`：`npm run build` → `npx cap sync` → `gradlew assembleDebug`（ABI split 僅 `arm64-v8a`，以 `release.keystore` 簽章）
   → 重新命名為 `AVD_<版號>_arm64-v8a.apk`；接著 UPX 壓縮 sidecar → `npm run tauri:build` → `AVD_<版號>_x64_zh-TW.msi`。
3. `release_avd.ps1`（不在版控內）：`gh release create v<版號>` 上傳 APK 與 MSI，標題 `v<版號> 官方發布`。

App 內自動更新（`UpdateService.ts`）向 `releases/latest` 查詢，**同一個 Release** 同時供 Android 找 `.apk`、
Windows 找 `.msi`；找不到對應附件時會退回開啟 Release 網頁。

## Goals / Non-Goals

**Goals**：在 GitHub 合併 PR 即可完成編譯與發布；產物命名、簽章、Release 格式與現行完全相同，App 端無感。

**Non-Goals**：見 proposal.md。

## Decisions

### D1 觸發方式：推送到 main，且版號尚未發布（2026-12-12 修訂）
原設計以推送 `v*` 標籤為觸發，但 Claude 的雲端工作階段無法推送標籤與 main（HTTP 403），每次都得由使用者打標籤。
改為：每次推送到 main 都執行「版號檢查」工作，讀 `package.json` 的版號並查詢遠端是否已有標籤 `v<版號>`：

- **沒有** → 這是一次進版，編譯並發布。
- **已有** → 版號沒變（只改文件、或該版已發布），其餘工作全部略過，不編譯也不發布。

「是否發版」因此由「有沒有進版」決定，與現行「進版 commit → 發布」一一對應；使用者唯一要做的是在 GitHub 合併 PR，
這一下同時是上版前的把關。
另保留 `workflow_dispatch` 供「只想拿到 APK、不發布」的情境，產物以 Actions artifact 保存 7 天；
手動觸發時版號檢查也會在記錄中說明「合併到 main 後是否會發布」。

### D2 沿用 `assembleDebug`，不改為 `assembleRelease`
本機一直以 debug build type 搭配 release 金鑰發版。改成 release build 會改變 `debuggable` 等行為，
屬於另一個議題；本 change 目標是「同樣的東西換地方編」，不夾帶行為變更。

### D3 版號一致性檢查放在最前面
`package.json` 的版號必須等於 `package.json`、`tauri.conf.json`、`Cargo.toml`、
`build.gradle versionName`。檢查失敗即中止，避免發出「標籤 v1.0.145、App 自認 1.0.144」導致
自動更新無限提示的版本。

### D4 APK 與 MSI 皆成功才發布
若只發 APK，Windows 端 App 會看到新版本卻找不到 `.msi`，只能退回開網頁，體驗變差。
故 Release 工作 `needs: [android, windows]`，任一失敗就不建立 Release。

### D5 不設測試版（2026-12-12 修訂）
原設計以含 `-` 的標籤發布預先發行版供試跑。使用者決定不設測試版：改完即進版正式發布，每次都是新的發布紀錄。
發布前的驗證由開發分支上的手動觸發（只編譯）與合併前的 PR 承擔。

### D6 標籤由工作流程建立；Release 內文取自 PR 標題（2026-12-12 修訂）
發布工作以 `gh release create v<版號> --target <合併後的 commit>` 同時建立標籤與 Release。
內文取自該 commit 所屬 PR 的標題（GitHub API `commits/{sha}/pulls`），延續現行「說明文字 (v版號)」格式；
找不到 PR（例如直接推送到 main）時退回使用該 commit 的標題。
以 `GITHUB_TOKEN` 建立的標籤不會觸發其他工作流程，不會造成重複發布。

### D7 執行環境
- Node 22（Vite 8 需 20.19+）、JDK 21（Capacitor 8 需求）、Rust stable。
- 快取：npm、Gradle（`setup-java` 內建）、Rust（`Swatinem/rust-cache`），縮短第二次之後的時間。
- 不需要 UPX：實作時確認版控內的 `ffmpeg`、`rclone` sidecar 已是 UPX 壓縮後的檔案（`all.ps1` 就地壓縮後一併提交），
  雲端直接使用即可（`yt-dlp` 本來就不壓縮）。
- sidecar 執行檔已以 `x86_64-pc-windows-msvc` 檔名納入版控，與 `windows-latest` 的 Rust 目標平台相同，無需複製。
- Actions 版本採實作當下最新主版號：checkout@v7、setup-node@v7、setup-java@v6、upload-artifact@v7、download-artifact@v8。

### D8 進版腳本以 Node 撰寫
專案已依賴 Node，Windows 電腦、雲端工作階段、F8 的 Termux 都能執行，不需要 PowerShell。
`versionCode` 一律 +1；`Cargo.lock` 只改 `name = "app"`（本專案 Rust 套件名）那一筆的版號。

## 手機端發版流程（上線後）

1. Claude 在開發分支改完、執行 `node scripts/bump-version.mjs <新版號>`、完成驗證後推送，並開 PR（標題即更新說明）。
2. 合併 PR：使用者已授權 Claude 以 GitHub API 自行合併（2026-12-13 起，v1.0.146 首次如此發布）；使用者也可自己在 GitHub 按「合併」。
3. 約 10–15 分鐘後標籤與 Release 出現，App 內自動更新即可收到；F8 上（APK 檔名含版號，故先向 API 查網址）：
   ```bash
   curl -s https://api.github.com/repos/JohnLiang119/avd/releases/latest \
     | grep -o 'https://[^"]*arm64-v8a\.apk' | head -1 | xargs curl -L -o avd.apk
   adb -s <電視IP>:5555 install -r avd.apk
   ```

## 驗證計畫

1. 開發分支手動觸發：版號檢查判斷「1.0.145 尚未發布」，Android 與 Windows 皆編譯成功，發布工作依設計略過。
2. 首次正式使用：合併 v1.0.145 的 PR → 確認自動建立標籤 `v1.0.145` 與 Release，標題、內文、附件正確。
3. 在已裝 v1.0.144 的裝置上以 App 內自動更新升級 → 必須成功（驗證 R3 簽章相容）。
