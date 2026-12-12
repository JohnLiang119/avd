## 1. 進版腳本

- [x] 1.1 新增 `scripts/bump-version.mjs`：更新 6 個檔案的版號，`versionCode` +1；另提供 `--check <版號>` 模式供雲端檢查一致性。
- [x] 1.2 本機驗證：進版結果與過去進版 commit（如 v1.0.143→v1.0.144）的 diff 形式完全一致；`--check` 對一致／不一致皆正確回報。

## 2. 雲端工作流程 `.github/workflows/release.yml`

- [x] 2.1 版號檢查工作：標籤去掉 `v` 與 `-` 後綴後執行 `--check`。
- [x] 2.2 Android 工作：npm ci → npm test → build → cap sync android → assembleDebug → 重新命名 APK。
- [x] 2.3 Windows 工作：npm ci → tauri build → 收集 MSI（sidecar 已為 UPX 壓縮版，免壓縮）。
- [x] 2.4 發布工作：兩者皆成功才建立 Release；標籤含 `-` 為預先發行版；內文取自標籤說明；同名已存在則覆蓋附件。
- [x] 2.5 手動觸發（workflow_dispatch）只編譯、產物存成 Actions artifact。
- [x] 2.6 修正 `package-lock.json` 缺少 `@emnapi/runtime`（Linux 上 `npm ci` 因 lock 不同步而拒絕安裝；npm 10/11/12 重新產生結果相同）。
- [x] 2.7 actionlint 語法檢查通過；本機 `npm ci`、`npm test`（513 項）、`npm run build` 通過。

## 3. 規格

- [x] 3.1 新增 delta 規格 `specs/cloud-build-release/spec.md`（UTF-8 無 BOM）。

## 4. 驗證

- [x] 4.1 推送分支，確認 `.github/workflows/` 的推送權限（推送成功，R2 未發生）。
- [/] 4.2 推送測試標籤 `v1.0.144-test.1`，三個工作皆成功並產生預先發行版。
- [ ] 4.3 在已裝 v1.0.144 的裝置上 `adb install -r` 雲端 APK 成功（簽章相容，需使用者於裝置操作）。
- [ ] 4.4 確認 App 內檢查更新看不到預先發行版；刪除測試用預先發行版與標籤。
