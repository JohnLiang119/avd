## Why

使用者指示（2026-12-24）：本機修改 AVD 後改走雲端發布。推送 main 本來就會觸發 `release.yml`，
再跑本機 `publish_all.ps1` 會重複發布同一版號。

## What Changes

- 本機工作階段改為：驗證、進版、推送 main，由雲端建置並發布。
- `avd_s/publish_all.ps1` 保留作備援。

## Capabilities

### New Capabilities
<!-- 無 -->

### Modified Capabilities
- `agent-rules`: 發布方式由本機腳本改為雲端工作流程。

## Impact

- `CLAUDE.md` 與 `agent-rules` 規格。不改 App 程式碼，不進版。
