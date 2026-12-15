## 1. 前端

- [x] 1.1 `src/services/screenRecorder.ts`：檔名、ffmpeg 參數（ddagrab／gdigrab）、時間格式化純函式與錄影狀態機（相依可注入）。
- [x] 1.2 `src/services/__tests__/screenRecorder.spec.ts`：純函式、開始／停止／備援／連按／意外結束。
- [x] 1.3 `src/composables/useScreenRecorder.ts`：接上 Tauri（sidecar、fs、path、全域熱鍵）、計時、Toast。
- [x] 1.4 `src/App.vue`：Windows 版「開啟資料夾」旁新增錄影按鈕，並接錯誤紀錄。

## 2. 原生端

- [x] 2.1 `package.json`：新增 `@tauri-apps/plugin-global-shortcut`。
- [x] 2.2 `src-tauri/Cargo.toml`、`Cargo.lock`、`src/lib.rs`：新增並於桌面版初始化 `tauri-plugin-global-shortcut`。
- [x] 2.3 `capabilities/default.json`：`global-shortcut:allow-register`／`unregister`／`is-registered`、`shell:allow-stdin-write`、`shell:allow-kill`、`fs:allow-mkdir`。

## 3. 驗證與發布

- [x] 3.1 `npm test`、`npx vue-tsc --noEmit`、`npm run build`。
- [x] 3.2 修改了 Rust：以開發分支手動觸發 `release.yml`（只編譯）確認 APK 與 MSI。
- [ ] 3.3 進版、PR、合併、確認 Release 含 APK 與 MSI。
