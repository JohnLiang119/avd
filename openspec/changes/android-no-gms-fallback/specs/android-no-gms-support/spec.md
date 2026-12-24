## Purpose

讓沒有 Google Play 服務的 Android 裝置仍可使用 AVD。

## ADDED Requirements

### Requirement: 沒有 Google Play 服務仍可使用
系統 SHALL 在 Cronet 無法初始化時照常載入下載插件，並以一般 HTTP 連線完成原本經 Cronet 的下載。

#### Scenario: 裝置沒有 Google Play 服務
- **WHEN** 在沒有 Google Play 服務的裝置啟動 App
- **THEN** 下載插件載入成功，且 TikTok 下載改走一般 HTTP 連線
