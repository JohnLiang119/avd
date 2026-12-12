## Why

使用者指示（2026-12-13）：之後在 Claude 雲端工作階段對 AVD 的任何修改，都由 Claude 自動合併並重新發布，不必再詢問。
v1.0.146 已以此方式發布（Claude 以 GitHub API 合併 PR，雲端工作流程自動建立標籤與 Release）。

雲端工作階段每次都是新的對話，口頭授權不會留存；須寫入每次都會載入的 `CLAUDE.md` 與 `agent-rules` 規格，
之後的工作階段才會照做。

## What Changes

- `CLAUDE.md` 新增「雲端工作階段的發布規則」：驗證通過後進版、開 PR、以 GitHub API 自行合併，確認 Release 產生後回報；
  只改文件時合併但不進版（雲端自動略過發布）；驗證或雲端編譯失敗時不得合併。
- `agent-rules` 規格新增對應需求。現有「發布腳本由 Agent 自動執行」（Windows 電腦上的 `publish_all.ps1`）不變，
  兩者分別適用於電腦與雲端工作階段。

## Capabilities

### New Capabilities
<!-- 無 -->

### Modified Capabilities
- `agent-rules`: 新增「雲端工作階段自動合併並發布」需求。

## Impact

- `CLAUDE.md`、`openspec/changes/cloud-auto-release-rule/`。不修改 App 程式碼，故本身不進版、不發布。

## 非目標 (Non-goals)

- 不改變雲端發布工作流程（`release.yml`）本身。
- 不繞過雲端工作階段的權限限制：合併經 GitHub API 進行，標籤與 Release 由工作流程建立。
