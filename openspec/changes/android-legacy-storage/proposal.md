## Why

Android 8.1 的小米平板下載完成後儲存到相簿時丟 `SecurityException`：App 沒有宣告
`WRITE_EXTERNAL_STORAGE`。Android 10 以上不需要，舊版一定要。

## What Changes

- API 28 以下宣告並在下載前請求儲存權限。
- API 28 以下直接寫入 `Movies`／`Music`（含子資料夾），再交給媒體庫掃描。

## Capabilities

### New Capabilities
- `android-legacy-storage`: Android 9 以下的下載結果可存到公用資料夾。

### Modified Capabilities
<!-- 無 -->

## Impact

- `AndroidManifest.xml`、`YoutubeDlPlugin.java`。Android 10 以上行為不變。
