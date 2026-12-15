## Why

使用者希望在 Windows 電腦上，**按 F8 就開始錄製螢幕、再按一次 F8 就停止**，並且直接得到 **MP4** 檔，
不必另外安裝錄影軟體，也不必事後轉檔。AVD 的 Windows 版已經隨附完整版 ffmpeg（含 `ddagrab`、`gdigrab`、`libx264`），
因此不需要新增任何大型相依，只需補上「全域熱鍵」與錄影流程。

## What Changes

- Windows 版新增**螢幕錄影**：F8 為全域熱鍵（AVD 在背景、被其他視窗蓋住時也有效），切換「開始／停止」。
- 以內建 ffmpeg 擷取整個主螢幕並以 H.264 編碼成 MP4（`yuv420p`、`+faststart`，一般播放器與手機都能直接播）。
- 優先使用 `ddagrab`（Desktop Duplication，不受 Windows 顯示縮放影響）；若啟動即失敗（例如遠端桌面、無 GPU），
  自動改用 `gdigrab` 重試一次。
- 存檔位置：`下載/AVD/錄影/AVD錄影_yyyyMMdd_HHmmss.mp4`，停止後以 Toast 顯示檔名；「開啟資料夾」維持原行為。
- 主畫面（僅 Windows 版）在「開啟資料夾」旁新增「錄影」按鈕：閒置時顯示「錄影 F8」，錄製中顯示「停止 mm:ss」，
  也可用滑鼠操作，不必記得熱鍵。
- 新增原生相依：`tauri-plugin-global-shortcut`（Rust）與 `@tauri-apps/plugin-global-shortcut`（前端）；
  權限新增 `global-shortcut`、`shell:allow-stdin-write`、`shell:allow-kill`、`fs:allow-mkdir`。

## Non-goals

- **不錄聲音**（系統音訊／麥克風）。Windows 沒有隨附可用的環回錄音裝置，列為後續提案。
- 不支援選擇螢幕區域、視窗或多螢幕；固定錄主螢幕。
- 不提供 Android 版（手機本身有系統內建螢幕錄影）。
- 不提供自訂熱鍵、畫質或幀率設定（固定 30 fps、CRF 23）。

## Impact

- 前端：`src/services/screenRecorder.ts`（純函式與錄影狀態機）、`src/composables/useScreenRecorder.ts`、`src/App.vue`。
- 原生：`src-tauri/Cargo.toml`（Cargo.lock）、`src-tauri/src/lib.rs`、`src-tauri/capabilities/default.json`。
- 因為新增原生外掛，發布前須以 `release.yml`（`workflow_dispatch`）確認 APK 與 MSI 皆可編譯。
