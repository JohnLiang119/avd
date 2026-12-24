## REMOVED Requirements

### Requirement: 發布腳本由 Agent 自動執行
**Reason**: 推送 main 已由雲端工作流程建置並發布。
**Migration**: 改依「本機工作階段經雲端發布」。

## ADDED Requirements

### Requirement: 本機工作階段經雲端發布
本機工作階段完成 AVD 修改並通過建置驗證後，Agent MUST 進版、提交並推送 `main`，由 `release.yml` 發布，
MUST NOT 再詢問，也 MUST NOT 同時執行 `avd_s/publish_all.ps1`。失敗時 MUST NOT 重試或繞過防呆。

#### Scenario: 修正完成
- **WHEN** Agent 完成程式修正並通過建置驗證
- **THEN** Agent 進版並推送 `main`，確認 Release 產生後回報版本與連結
