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
- [x] 2.8 Android 工作新增簽章憑證檢查（apksigner 比對 SHA-256 `1dca4521…e081536a`，與 v1.0.144 發布版及 `release.keystore` 相同）。

## 3. 規格

- [x] 3.1 新增 delta 規格 `specs/cloud-build-release/spec.md`（UTF-8 無 BOM）。

## 4. 驗證

- [x] 4.1 推送分支，確認 `.github/workflows/` 的推送權限（推送成功，R2 未發生）。
- [x] 4.2 雲端編譯驗證：雲端工作階段推送標籤被拒（HTTP 403，僅能推送開發分支），改為暫時以開發分支觸發「只編譯不發布」。
  - [x] 4.2.1 第 1 次（9bb20eb）：版號檢查、Android（約 3 分鐘）、Windows（約 8 分鐘）皆成功，發布工作依設計略過。
  - [x] 4.2.2 第 2 次（7ac5c52）：加入簽章憑證檢查後重跑，全部成功（有快取約 4 分鐘），記錄顯示「簽章憑證與歷來發布版一致」。
  - [x] 4.2.3 移除暫時的開發分支觸發。
- [x] 4.3 ~~由使用者推送測試標籤 `v1.0.144-test.1`~~ 取消：改為合併到 main 即發布、不設測試版（見 5）。
- [x] 4.4 簽章相容：2.8 的自動檢查在雲端實跑通過（憑證與發布版相同即可覆蓋安裝）；裝置實測可待 4.3 的預先發行版產生後選做。
- [x] 4.5 ~~確認 App 內檢查更新看不到預先發行版~~ 取消：不設測試版（見 5）。

## 5. 修訂：合併到 main 即發布（2026-12-12）

- [x] 5.1 proposal.md、design.md（D1、D3、D5、D6、發版流程、驗證計畫）與 delta 規格改寫為「合併到 main 即發布、不設測試版」。
- [x] 5.2 `release.yml`：觸發改為推送到 main ＋手動觸發；版號檢查讀 `package.json` 並查詢遠端是否已有 `v<版號>`，已有則略過其餘工作。
- [x] 5.3 `release.yml`：發布工作以 `gh release create --target` 建立標籤與 Release，內文取自 PR 標題（無 PR 時用 commit 標題）；移除預先發行版。
- [x] 5.4 actionlint 通過；開發分支手動觸發：版號檢查判斷「尚未發布」、兩平台編譯成功、發布工作略過。
  （run 49000426174，75409e1：記錄為「v1.0.145 尚未發布，合併到 main 後將自動發布」；另於本機以 API 確認 `v1.0.144` 判定已發布、`v1.0.145` 與 `v1.0.14` 判定未發布。）
- [x] 5.5 首次正式使用：合併 v1.0.145 的 PR 後確認自動建立標籤 `v1.0.145` 與 Release（由使用者合併）。
  （PR #1 合併為 b555077，run 49002281917 四個工作皆成功；標籤 `v1.0.145` 指向 b555077，Release「v1.0.145 官方發布」為最新正式版，附 APK 與 MSI，內文取自 PR 標題。）
