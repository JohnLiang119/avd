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

## 5. 修訂：投放中再投放第二部（v1.0.145 實機回報 SYSTEM_ERROR）

- [x] 5.1 `CastSession`：新增 `load()`，在既有播放器上換片；只採信目前 mediaSessionId 的狀態，舊影片的「已中斷」不視為結束。
- [x] 5.2 `CastSession.start`：LAUNCH 失敗（LAUNCH_ERROR）時間隔 1.5 秒最多重試 2 次。
- [x] 5.3 `TvCastManager.cast`：同一台電視投放中時沿用連線換片，失敗再退回重新連線；更新通知與狀態的標題。
- [x] 5.4 delta 規格補「投放中再投放另一部」情境。
- [x] 5.5 驗證：模擬接收端重現（啟動時先回 LAUNCH_ERROR、換片時先送舊影片 INTERRUPTED）並確認修正；本機與雲端編譯。
  （換片：舊影片 INTERRUPTED 被忽略、第二部接著播；啟動：第一次 SYSTEM_ERROR 後 1.5 秒重試成功；原有啟動／暫停／停止／播完／載入失敗流程不變。）
- [ ] 5.6 實機：投放中再投放第二部、第三部；按停止後立刻再投放。

## 6. 修訂：倒退、前進與拖曳進度

- [x] 6.1 `CastProtocol.seek` 與 JUnit；`CastSession`／`TvCastManager`／`TvCastPlugin` 加 `seek`。
- [x] 6.2 `tvCast.ts`：`seekCast` 與純函式 `clampSeekTarget`（含 vitest）。
- [x] 6.3 `visualLanguage.ts`：新增倒退（«）、前進（»）字元並更新測試。
- [x] 6.4 `App.vue`：控制面板加倒退 10 秒、前進 30 秒與可拖曳的進度條。
- [x] 6.5 delta 規格補「倒退、前進與拖曳進度」；模擬接收端驗證 SEEK；本機與雲端編譯。
- [ ] 6.6 實機：倒退、前進、拖曳進度。

## 7. 修訂：音量控制

- [x] 7.1 `CastProtocol.setVolume`／`setMuted`／`parseReceiverVolume` 與 JUnit。
- [x] 7.2 `CastSession` 解析 RECEIVER_STATUS 的音量並回報、`setVolume`／`setMuted`；`TvCastManager` 狀態含音量；`TvCastPlugin.setVolume`。
- [x] 7.3 `tvCast.ts`：`setCastVolume`、狀態型別與純函式（音量百分比換算），含 vitest（靜音鈕以文字標示，與「換電視」相同，不新增字元）。
- [x] 7.4 `App.vue`：控制面板加音量條與靜音鈕。
- [x] 7.5 delta 規格補「調整音量」；模擬接收端驗證；本機與雲端編譯。
  （模擬接收端：啟動時取得音量 50%，調到 30%、靜音、取消靜音皆正確且回報回到 App；原有流程全數通過。JUnit 34 項、vitest 537 項。）
- [ ] 7.6 實機：拖曳音量、靜音／恢復、用遙控器調音量後面板跟著變。

## 8. 修訂：只聽聲音

- [x] 8.1 `CastProtocol`：`load` 可指定起始位置；`audioOnlyMime`（JUnit）。
- [x] 8.2 `CastSession`／`TvCastManager`：投放可選只聽聲音；`setAudioOnly` 以目前位置重新載入；狀態含 `audioOnly`。
- [x] 8.3 `TvCastPlugin`：`cast` 接受 `audioOnly`；新增 `setAudioOnly`。
- [x] 8.4 `tvCast.ts`、`App.vue`：記住選擇；控制面板「只聽聲音／顯示畫面」切換。
- [x] 8.5 delta 規格補情境；模擬接收端驗證（LOAD 的 contentType 與 currentTime）；本機與雲端編譯。
- [ ] 8.6 實機：投放中切換只聽聲音／顯示畫面，位置接續；下次投放沿用選擇。

