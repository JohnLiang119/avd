## ADDED Requirements

### Requirement: 合併到 main 且版號尚未發布時觸發雲端編譯與發布
推送（含合併 PR）到 main 時，系統 MUST 讀取 `package.json` 的版號，並在遠端尚無標籤 `v<版號>` 時於 GitHub Actions 自動編譯 Android APK 與 Windows MSI 並發布，無須使用者的電腦參與，也無須使用者建立標籤。版號已有對應標籤時 MUST 略過編譯與發布。

#### Scenario: 合併進版的 PR
- **WHEN** 使用者合併將版號進到 `1.0.145` 的 PR，且遠端沒有標籤 `v1.0.145`
- **THEN** 系統依序執行版號檢查，再同時編譯 `AVD_1.0.145_arm64-v8a.apk` 與 `AVD_1.0.145_x64_zh-TW.msi`，兩者皆成功後發布

#### Scenario: 版號沒有變更
- **WHEN** 推送到 main 的變更沒有進版，遠端已有標籤 `v<目前版號>`
- **THEN** 系統略過編譯與發布，不產生任何 Release

#### Scenario: 手動觸發僅編譯
- **WHEN** 使用者或 Claude 以手動觸發執行工作流程
- **THEN** 系統編譯 APK 與 MSI 並保存為 Actions 產物 7 天
- **AND** 系統 MUST NOT 建立任何標籤，也不建立或修改任何 GitHub Release

### Requirement: 編譯前檢查版號一致
系統 MUST 在編譯前確認 `package.json` 的版號與 `package-lock.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml`、`src-tauri/Cargo.lock`、`android/app/build.gradle` 的版號完全一致。

#### Scenario: 版號不一致
- **WHEN** `package.json` 為 `1.0.145` 而任一檔案的版號仍為 `1.0.144`
- **THEN** 工作流程失敗並列出不一致的檔案，不進行編譯，也不建立標籤與 Release

### Requirement: APK 簽章須與歷來發布版相同
系統 MUST 在 Android 編譯後以 `apksigner` 驗證 APK，並確認簽章憑證的 SHA-256 與歷來發布版（`release.keystore` 別名 `avd`）相同；不符時 MUST 判定編譯失敗，不得發布。

#### Scenario: 簽章憑證不符
- **WHEN** 雲端產出的 APK 以其他金鑰（例如 Android 預設除錯金鑰）簽章
- **THEN** Android 工作失敗並指出憑證不符，不建立 Release，已安裝的使用者不會收到無法覆蓋安裝的更新

### Requirement: 兩個平台皆成功才發布
系統 MUST 僅在 APK 與 MSI 皆編譯成功後才建立 GitHub Release，避免某一平台的 App 內自動更新看到新版本卻找不到對應安裝檔。

#### Scenario: Windows 編譯失敗
- **WHEN** Android 編譯成功但 Windows 編譯失敗
- **THEN** 系統不建立 Release，Android 與 Windows 使用者都不會收到更新提示

#### Scenario: 同名 Release 已存在
- **WHEN** 遠端已存在與標籤同名的 Release
- **THEN** 系統以新產物覆蓋其附件，不重複建立 Release

### Requirement: Release 標題與內文沿用現行格式
系統 MUST 於發布時建立指向該次合併 commit 的標籤 `v<版號>`，Release 標題 MUST 為 `v<版號> 官方發布` 並設為最新版；內文取自該 commit 所屬 PR 的標題並以「說明 (v<版號>)」格式呈現，找不到 PR 時改用該 commit 的標題。

#### Scenario: 合併 PR 發版
- **WHEN** 使用者合併標題為「新增投放到電視」、版號為 `1.0.145` 的 PR
- **THEN** 系統建立標籤 `v1.0.145`，Release 標題為 `v1.0.145 官方發布`，內文為 `新增投放到電視 (v1.0.145)`

### Requirement: 進版腳本一次更新所有版號
`scripts/bump-version.mjs <版號>` MUST 一次更新上述 6 個檔案的版號，並將 `versionCode` 加 1；進版前各檔版號不一致或新版號與目前相同時 MUST 拒絕執行且不修改任何檔案。

#### Scenario: 正常進版
- **WHEN** 目前 6 處版號皆為 `1.0.144`、`versionCode` 為 181，執行 `node scripts/bump-version.mjs 1.0.145`
- **THEN** 6 處版號皆變為 `1.0.145`，`versionCode` 變為 182，其餘內容與格式不變

#### Scenario: 檢查模式
- **WHEN** 執行 `node scripts/bump-version.mjs --check 1.0.145`
- **THEN** 系統只逐檔列出比對結果，不修改檔案；全部一致時結束碼為 0，否則為非 0
