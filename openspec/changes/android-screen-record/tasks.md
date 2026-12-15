## 1. 原生端（Java）

- [x] 1.1 `ScreenRecordProfile`：輸出尺寸（偶數、長邊 ≤1920）、位元率、檔名（純函式）與 JUnit。
- [x] 1.2 `ScreenRecordManager`：狀態單例與監聽。
- [x] 1.3 `ScreenRecordService`：前景服務（mediaProjection）、MediaProjection、VirtualDisplay、MediaRecorder、MediaStore 存檔、通知與「停止」。
- [x] 1.4 `ScreenRecordPlugin`：start（含通知權限與系統授權視窗）／stop／getStatus 與 `recordStatus` 事件；`MainActivity` 註冊。
- [x] 1.5 `AndroidManifest.xml`：`FOREGROUND_SERVICE_MEDIA_PROJECTION` 權限與服務宣告。

## 2. 前端

- [x] 2.1 `src/services/screenRecordAndroid.ts` 與 vitest。
- [x] 2.2 `src/composables/useAndroidScreenRecord.ts`。
- [x] 2.3 `src/App.vue`：第二排最左（取代空白佔位）新增錄影鈕。

## 3. 驗證與發布

- [x] 3.1 `npm test`、`npx vue-tsc --noEmit`、`npm run build`。
- [ ] 3.2 以開發分支手動觸發 `release.yml`（只編譯）確認 APK 與 MSI。
- [ ] 3.3 進版、PR、合併、確認 Release 含 APK 與 MSI。
