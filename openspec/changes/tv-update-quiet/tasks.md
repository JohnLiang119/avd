# 任務

## 1. 規格
- [x] 1.1 找出打斷的原因；比對兩版 PrimeKey 發布檔；撰寫 proposal、design、spec。

## 2. 程式
- [x] 2.1 `UpdatePolicy`（閒置判斷、安裝畫面狀態）與 `UpdatePolicyTest`。
- [x] 2.2 `ApkContent`（APK 內容比對）與 `ApkContentTest`。
- [x] 2.3 `TvUpdater`：閒置才跳、同一版只問一次、PrimeKey 內容比對、`AUTO_UPDATE` 與 `CHECK_UPDATE`、清理工作階段。
- [x] 2.4 `ReceiverActivity` 提供畫面狀態；`AutoCleaner` 的權限判斷改為共用；`AndroidManifest.xml` 加 `<queries>`。

## 3. 驗證與發布
- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、實際 Release APK 比對、`npm test`、`vue-tsc`、`npm run build`。
  - 電視端 JUnit 116 項通過；`npm test` 632 項通過；`vue-tsc`、`npm run build` 通過。
  - PrimeKey 1.0.198／1.0.199／1.0.200 互比皆相同；TVReceiver 1.0.199 對 1.0.200 為 `classes4.dex 不同`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版、PR、合併、確認 Release。
  - 開發分支 run 52755532962 成功；PR #49 合併（803d2d4）；main run 52756447291 成功。
  - Release v1.0.201 含 4 個安裝檔；`TVReceiver_1.0.201.apk` 內有 `UpdatePolicy`、`ApkContent`、`AUTO_UPDATE`。
  - 發布檔 `PrimeKey_1.0.201.apk` 對 1.0.200、1.0.199 比對結果皆為相同（電視不會要求更新 PrimeKey）。
- [ ] 3.3 實機（使用者）：看影片時不跳、回桌面 3 分鐘後才跳、取消後不再跳、PrimeKey 不再要求更新、adb 開關。
