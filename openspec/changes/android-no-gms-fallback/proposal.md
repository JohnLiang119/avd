## Why

小米平板 4 移除 Google Play 服務後，AVD 啟動即整個失效：`YoutubeDlPlugin.load()` 呼叫
`CronetDownloader.init()`，而 `play-services-cronet` 在沒有 Google Play 服務時 `build()` 會丟例外，
使插件載入失敗（`"YoutubeDl" plugin is not implemented on android`），下載、車機藍牙、早報鬧鐘全部不能用。

## What Changes

- Cronet 初始化失敗只記 log，不影響插件載入。
- Cronet 不可用時，TikTok 下載改用 `HttpURLConnection`（新增 `HttpDownloader`）。
- 有 Google Play 服務的裝置行為不變。

## Capabilities

### New Capabilities
- `android-no-gms-support`: 沒有 Google Play 服務的 Android 裝置仍可使用 AVD。

### Modified Capabilities
<!-- 無 -->

## Impact

- `CronetDownloader.java`、`HttpDownloader.java`（新增）與其單元測試。
