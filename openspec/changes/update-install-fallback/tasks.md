## 1. 實作

- [x] 1.1 `UpdateService`：`downloadAndInstall` 在 Android 回傳 APK 路徑；新增 `installDownloadedApk(filePath)`。
- [x] 1.2 `App.vue`：叫起安裝程式後顯示說明與「重新開啟安裝」「瀏覽器下載」「關閉」。

## 2. 規格

- [x] 2.1 delta 規格 `specs/auto-update/spec.md`（UTF-8 無 BOM）。

## 3. 驗證

- [x] 3.1 本機：`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 實機：自 1.0.145 更新到 1.0.146 時確認三個按鈕可用。
