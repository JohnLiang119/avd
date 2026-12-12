## Context

現行發版流程（皆在使用者的 Windows 電腦）：

1. 進版 commit（`chore: 版本進版至 vX`）改 6 個檔案的版號。
2. `all.ps1`：`npm run build` → `npx cap sync` → `gradlew assembleDebug`（ABI split 僅 `arm64-v8a`，以 `release.keystore` 簽章）
   → 重新命名為 `AVD_<版號>_arm64-v8a.apk`；接著 UPX 壓縮 sidecar → `npm run tauri:build` → `AVD_<版號>_x64_zh-TW.msi`。
3. `release_avd.ps1`（不在版控內）：`gh release create v<版號>` 上傳 APK 與 MSI，標題 `v<版號> 官方發布`。

App 內自動更新（`UpdateService.ts`）向 `releases/latest` 查詢，**同一個 Release** 同時供 Android 找 `.apk`、
Windows 找 `.msi`；找不到對應附件時會退回開啟 Release 網頁。

## Goals / Non-Goals

**Goals**：手機推送標籤即可完成編譯與發布；產物命名、簽章、Release 格式與現行完全相同，App 端無感。

**Non-Goals**：見 proposal.md。

## Decisions

### D1 觸發方式：推送 `v*` 標籤，而非每次推送 main
不是每次改程式都要發版；以標籤作為「要發版」的明確意圖，與現行「進版 commit → 發布」一一對應。
另保留 `workflow_dispatch` 供「只想拿到 APK 測試、不發布」的情境，產物以 Actions artifact 保存 7 天。

### D2 沿用 `assembleDebug`，不改為 `assembleRelease`
本機一直以 debug build type 搭配 release 金鑰發版。改成 release build 會改變 `debuggable` 等行為，
屬於另一個議題；本 change 目標是「同樣的東西換地方編」，不夾帶行為變更。

### D3 版號一致性檢查放在最前面
標籤去掉 `v` 與後綴（`-test.1` 等）後，必須等於 `package.json`、`tauri.conf.json`、`Cargo.toml`、
`build.gradle versionName`。檢查失敗即中止，避免發出「標籤 v1.0.145、App 自認 1.0.144」導致
自動更新無限提示的版本。

### D4 APK 與 MSI 皆成功才發布
若只發 APK，Windows 端 App 會看到新版本卻找不到 `.msi`，只能退回開網頁，體驗變差。
故 Release 工作 `needs: [android, windows]`，任一失敗就不建立 Release。

### D5 標籤含 `-` 時發布為預先發行版
GitHub 的 `releases/latest` 不回傳預先發行版，App 內自動更新完全看不到它，可用來安全試跑整條流程
（例如首次上線驗證 R3）。試跑完可直接刪除該預先發行版與標籤。

### D6 Release 內文取自標籤說明
在手機上以 `git tag -a v1.0.145 -m "更新內容"` 建立標籤，說明文字即 Release 內文，延續現行
「說明文字 (v版號)」格式；若為輕量標籤則退回使用該 commit 的標題。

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

1. 對 Claude 說：「把 AVD 進版到 1.0.145，更新說明寫『…』，發布」。
2. Claude 執行 `node scripts/bump-version.mjs 1.0.145`、commit、`git tag -a v1.0.145 -m "…"`、推送 main 與標籤。
3. 約 10–30 分鐘後 Release 出現；F8 上（APK 檔名含版號，故先向 API 查網址）：
   ```bash
   curl -s https://api.github.com/repos/JohnLiang119/avd/releases/latest \
     | grep -o 'https://[^"]*arm64-v8a\.apk' | head -1 | xargs curl -L -o avd.apk
   adb -s <電視IP>:5555 install -r avd.apk
   ```

## 驗證計畫

1. 推送 `v1.0.144-test.1` 測試標籤（版號檢查需容許後綴）→ 確認三個工作都成功、產生預先發行版。
2. 在已裝本機版 v1.0.144 的裝置上 `adb install -r` 雲端 APK → 必須成功（驗證 R3 簽章相容）。
3. 確認 App 內「檢查更新」看不到預先發行版。
4. 刪除測試用預先發行版與標籤。
