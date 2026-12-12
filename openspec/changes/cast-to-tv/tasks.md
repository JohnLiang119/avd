## 1. 原生端（Java）

- [x] 1.1 `CastMessageCodec`：CastMessage 的 Protobuf 編解碼與長度前綴（純函式）。
- [x] 1.2 `CastProtocol`：Cast JSON 訊息組裝與狀態解析、SSDP／描述檔解析、同網段位址挑選、Range 解析、MIME 判斷（純函式）。
- [x] 1.3 `CastDiscovery`：逐介面送出 SSDP（DIAL）M-SEARCH，讀描述檔取得名稱與 UDN；搜尋期間持有 MulticastLock。
- [x] 1.4 `CastChannel`：TLS 連電視 8009 埠、收發封包、心跳與斷線偵測。
- [x] 1.5 `CastSession`：CONNECT → LAUNCH 預設媒體接收器 → LOAD；播放／暫停／停止；狀態輪詢與結束判定。
- [x] 1.6 `CastMediaServer`：只服務目前檔案的串流伺服器（隨機權杖、Range、CORS）。
- [x] 1.7 `TvCastManager` 與 `CastService`：串起伺服器與連線的生命週期；前景服務持有 WakeLock／WifiLock，通知列可停止。
- [x] 1.8 `TvCastPlugin`：discover／cast／pause／resume／stop／getState 與 `castStatus` 事件；於 `MainActivity` 註冊。
- [x] 1.9 `AndroidManifest.xml`：`CHANGE_WIFI_MULTICAST_STATE` 權限與 `CastService` 宣告。
- [x] 1.10 JUnit：`CastMessageCodecTest`、`CastProtocolTest`（共 28 項，本機通過）。

## 2. 前端

- [x] 2.1 `src/services/tvCast.ts`：外掛封裝、型別與純函式（找回記住的電視、時間格式化），並補 vitest。
- [x] 2.2 `visualLanguage.ts`：新增投放（▭）與暫停（‖）動作字元並更新測試。
- [x] 2.3 `App.vue`：本機已下載項目（2 處）加投放鈕；選擇電視對話框（搜尋、清單、手動輸入 IP）；投放控制面板。
- [x] 2.4 錯誤顯示與寫入錯誤紀錄（`reportError`）。

## 3. 規格

- [x] 3.1 delta 規格 `specs/cast-to-tv/spec.md`（UTF-8 無 BOM）。

## 4. 驗證

- [x] 4.1 可行性實測（pychromecast，熱點模式）：播放與快轉正常。
- [x] 4.2 本機：JUnit（純函式）、`npm test`、`npm run build`、`vue-tsc --noEmit`。
  另以模擬的 Cast 接收端（本機 TLS 8009 埠）跑過 `CastSession` 全流程：啟動→暫停→停止、播放至 FINISHED、LOAD_FAILED。
- [x] 4.3 雲端編譯 APK（含 `compileDebugJavaWithJavac`）通過（Actions 手動觸發，僅編譯）。
- [ ] 4.4 實機（F8 + 小米電視）熱點模式與同一 Wi-Fi：搜尋、投放、暫停／繼續、遙控器快轉、停止、鎖屏 5 分鐘、電視重開後找回、MP3。
