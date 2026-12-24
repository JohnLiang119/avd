## Why

Android 版按播放是交給外部播放器。使用者希望可以在 App 內直接播放。

## What Changes

- 新增全螢幕播放頁面（media3 ExoPlayer）：播放、暫停、拖曳、前後 10 秒、播放速度、記住位置。
- 右上角保留「外部播放器」。
- 字幕、手勢音量不在本次範圍。
- 2026-12-24 追加：「隱藏」鈕，收起播放頁回到 App，聲音在背景播放（取代原先的畫面全黑做法）。
- 2026-12-24 追加：返回、「小視窗」或首頁鍵縮成子母畫面，關掉小視窗才停止；純音訊返回後背景播放。
- 2026-12-24 追加：關螢幕或切走時繼續播放（`PlayerService`），返回鍵停止；電視離開畫面即暫停。

## Capabilities

### New Capabilities
- `android-builtin-player`: Android 版內建影音播放。

### Modified Capabilities
<!-- 無 -->

## Impact

- `PlayerActivity`、`PlayerResume`（新增）、`YoutubeDlPlugin.playVideo`、Manifest、`media3-ui` 相依。Windows 版不變。
