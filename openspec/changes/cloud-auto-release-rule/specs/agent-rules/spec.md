## ADDED Requirements

### Requirement: 雲端工作階段自動合併並發布

在 Claude 雲端工作階段修改 AVD 後，Agent MUST 於驗證全數通過後自行開 PR 並以 GitHub API 合併到 main，MUST NOT 再詢問使用者是否合併或發布。App 有變更時 MUST 先以 `scripts/bump-version.mjs` 進版，合併後雲端工作流程自動建立標籤與 Release；Agent MUST 確認 Release 與 APK、MSI 皆已產生並回報。驗證項目：`npm test`、`npx vue-tsc --noEmit`、`npm run build`，修改原生程式時另須以開發分支手動觸發雲端編譯並成功。只修改文件、不影響 App 時 MUST NOT 進版。驗證或雲端編譯失敗時 MUST NOT 合併，MUST 如實回報。

#### Scenario: 修改 App 後自動發布

- **WHEN** Agent 在雲端工作階段完成 App 的修改且驗證全數通過
- **THEN** Agent 進版、推送開發分支、開 PR 並直接合併，確認新版 Release 含 APK 與 MSI 後回報版本與連結

#### Scenario: 只修改文件

- **WHEN** Agent 只修改文件或規格，App 沒有變更
- **THEN** Agent 不進版，開 PR 並合併；雲端工作流程判斷版號已發布而略過發布

#### Scenario: 驗證失敗

- **WHEN** 任一驗證或開發分支的雲端編譯失敗
- **THEN** Agent 不合併，回報失敗內容並停止
