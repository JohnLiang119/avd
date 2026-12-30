# 任務

## 1. 規格
- [x] 1.1 找出打斷的原因；比對兩版 PrimeKey 發布檔；撰寫 proposal、design、spec。

## 2. 程式
- [x] 2.1 `UpdatePolicy`（閒置判斷、安裝畫面狀態）與 `UpdatePolicyTest`。
- [x] 2.2 `ApkContent`（APK 內容比對）與 `ApkContentTest`。
- [x] 2.3 `TvUpdater`：閒置才跳、同一版只問一次、PrimeKey 內容比對、`AUTO_UPDATE` 與 `CHECK_UPDATE`、清理工作階段。
- [x] 2.4 `ReceiverActivity` 提供畫面狀態；`AutoCleaner` 的權限判斷改為共用；`AndroidManifest.xml` 加 `<queries>`。

## 3. 驗證與發布
- [ ] 3.1 本機：JUnit、以 Android 框架 jar 編譯、實際 Release APK 比對、`npm test`、`vue-tsc`、`npm run build`。
- [ ] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
- [ ] 3.3 實機（使用者）：看影片時不跳、回桌面 3 分鐘後才跳、取消後不再跳、PrimeKey 不再要求更新、adb 開關。
