﻿## Context

- 已下載項目以 `task.mediaUri` 記錄，Android 上通常是 MediaStore 的 `content://media/...`，少數為 `file://`。
- 現有播放鍵呼叫 `DownloadService.playVideo` → 原生端以 `ACTION_VIEW` 交給外部播放器（VLC 等）。
- 現有快傳伺服器 `LocalFileServer`（port 8080）會列出 Music／Movies 下的所有檔案，並以 `getLocalIpAddress()`
  （取第一個非 loopback 的 IPv4）組出網址。
- 電視（`MiTV-MSSP3`，Android TV 9）只有 Chromecast 接收端，沒有 DLNA。
- 主要使用情境：F8 開 4G 熱點、電視連上 F8（實測時 F8 熱點介面為 `10.174.50.221`、電視為 `10.174.50.203`）。
  次要情境：F8 與電視連同一台路由器的 Wi-Fi。

## Goals / Non-Goals

**Goals**：按一下就讓電視內建的 Chromecast 接收端串流播放手機上的檔案；熱點模式與一般 Wi-Fi 都能用；
投放期間可暫停、繼續、停止並看到進度。

**Non-Goals**：見 proposal.md。

## Decisions

### D1 自行實作 Cast 協定，不使用 Google 官方 Cast SDK
官方 SDK（`play-services-cast-framework`）以 MediaRouter 搜尋裝置，手機當熱點主機時**常找不到連在自己熱點上的
Chromecast**，而這正是本功能的主要情境；它也要求手機有 Google Play 服務。

Cast 協定本身很單純：TLS 連到電視 8009 埠，交換「4 位元組長度 + Protobuf `CastMessage`」封包，
內容是 JSON。`CastMessage` 只有 6 個欄位（版本、來源、目的地、命名空間、內容型別、JSON 字串），
手寫編解碼即可，不需要 Protobuf 函式庫。社群實作（VLC、pychromecast、node-castv2）已穩定使用十多年。

### D2 搜尋：SSDP（DIAL），並支援手動輸入 IP
- 實測確認從 F8 熱點介面送出 `ST: urn:dial-multiscreen-org:service:dial:1`，電視會回應
  `LOCATION: http://<IP>:8008/ssdp/device-desc.xml`，讀取描述檔即可得到 `friendlyName` 與 `UDN`。
- 以回應標頭的 `SERVER` 含 `Chromecast`、或描述檔的製造商資訊篩出 Chromecast 裝置。
- 不實作 mDNS（`_googlecast._tcp`）：SSDP 已足夠，少一套協定也少一個出錯點。
- 搜尋失敗時，對話框提供「手動輸入電視 IP」，直接連 8009 埠。

### D3 Cast 連線流程
1. 以 TLS 連到 `<電視IP>:8009`（略過憑證驗證，見 proposal.md R5）。
2. 對 `receiver-0` 送 `CONNECT`（命名空間 `urn:x-cast:com.google.cast.tp.connection`）。
3. 每 5 秒送 `PING`（`…tp.heartbeat`），回應電視的 `PING` 為 `PONG`；15 秒沒收到任何訊息即視為斷線。
4. 對 `receiver-0` 送 `LAUNCH`，`appId` 為預設媒體接收器 `CC1AD845`（`…com.google.cast.receiver`），
   從回傳的 `RECEIVER_STATUS` 取得該 App 的 `transportId`。
5. 對 `transportId` 送 `CONNECT`，再送 `LOAD`（`urn:x-cast:com.google.cast.media`），內容為串流網址、
   `contentType`（依副檔名）、`streamType: BUFFERED`、`metadata.title`。
6. 之後以 `PLAY`、`PAUSE`、`STOP`、`GET_STATUS` 控制與查詢（需帶 `mediaSessionId`）。

### D4 依電視所在網段選擇網路介面
- 搜尋時，對每個「已啟用、非 loopback、支援 multicast 的 IPv4 介面」各送一次 M-SEARCH，並記下回應是從哪個本機位址收到的。
- 投放時，串流網址使用與電視 IP **同一網段**的本機位址，而不是 `getLocalIpAddress()` 的第一個位址。
  熱點模式（熱點介面）與 Wi-Fi 模式（wlan0）都能正確運作，也不會誤用 4G 行動網路的位址。
- 手動輸入 IP 時，同樣依該 IP 挑選本機位址；找不到同網段位址就提示「手機與電視不在同一個網路」。

### D5 獨立的串流伺服器 `CastMediaServer`
- 沿用既有的 NanoHTTPD 依賴，監聽一個隨機埠，**只**回應 `/cast/<權杖>/<檔名>`，其他路徑一律 404。
- 以 `ContentResolver.openFileDescriptor` 讀取 `content://` 或 `file://`，支援 `HEAD` 與 `Range`（回 206），
  讓電視能探測長度與拖曳進度；回應正確的 `Content-Type`。
- 加上 `Access-Control-Allow-Origin: *`：預設媒體接收器是網頁程式，部分媒體格式的載入方式會檢查 CORS。
- 不重用 `LocalFileServer`：它會公開全部檔案清單，投放不需要、也不應該連帶開啟。

### D6 記住電視，但每次投放前先驗證
記住的內容為 UDN、顯示名稱與最後一次的 IP。下次投放時先直接連該 IP 的 8009 埠；連不上（電視關機或 DHCP 換了 IP）
就自動重新搜尋，依 UDN 找回同一台電視，找不到才請使用者重新選擇。

### D7 播放狀態
- 電視會主動推送 `MEDIA_STATUS`；另外每秒送一次 `GET_STATUS` 作為保險，更新面板的時間與狀態。
- `playerState` 為 `IDLE` 且 `idleReason` 為 `FINISHED`、`CANCELLED` 或 `ERROR`，即視為結束：關閉面板與串流服務；
  `ERROR` 時顯示「電視無法播放這個檔案」並寫入錯誤紀錄。
- 按「停止」時送 `STOP` 並對接收器送 `STOP`（關閉預設媒體接收器，電視回到原本畫面）。

### D8 前景服務維持串流
投放期間以前景服務持有 WakeLock 與 WifiLock，通知列顯示「投放中：<標題>」並附「停止」動作。
實作時評估沿用既有的 `KeepAliveService` 或另立 `CastService`：若沿用會與下載的計數互相干擾，則另立。

### D9 純函式抽出，便於 JUnit 測試
下列邏輯寫成不依賴 Android API 的靜態方法，以 JUnit 釘住：
- `CastMessage` 的 Protobuf 編碼與解碼（含長度前綴、多位元組 varint）。
- 解析 SSDP 回應標頭（`LOCATION`、`SERVER`、`USN`）與描述檔 XML（`friendlyName`、`UDN`）。
- 組 `LAUNCH`、`LOAD` 等 JSON 訊息；從 `RECEIVER_STATUS`／`MEDIA_STATUS` 取出 `transportId`、`mediaSessionId`、狀態與時間。
- 解析 `Range` 標頭。
- 依電視 IP 從本機位址清單挑出同網段的位址。

## UI

- 播放鍵旁的投放鈕：圖示依 `visualLanguage` 的「形狀對應動作」準則挑選單一字元，並補 `visualLanguage.spec.ts`。
- **選擇電視對話框**：搜尋中顯示轉圈；列出搜尋到的電視名稱；找不到時顯示可能原因（不同網段、電視未開機）
  與「手動輸入 IP」。
- **投放控制面板**（底部彈出）：電視名稱、標題、`目前時間 / 總長度`、暫停／繼續、停止、更換電視。

## 驗證計畫

1. **可行性實測**（實作前）：F8 上以 pychromecast 將手機上的 MP4 經熱點 IP 投到電視，確認可播放、可在電視上拖曳進度。
2. JUnit：D9 的純函式。
3. 本機：`npm run build`、`npm test`、`vue-tsc --noEmit`、`gradlew :app:compileDebugJavaWithJavac`。
4. 實機（F8 + 小米電視），兩種網路模式都要測：
   - 熱點模式：F8 開熱點，電視連 F8。
   - 同一 Wi-Fi：F8 與電視連同一台路由器。
   - 每種模式都測：搜尋 → 選擇 → 投放 MP4 → 暫停／繼續 → 在電視上拖曳進度 → 停止；手機鎖螢幕 5 分鐘仍持續播放；
     電視關機後再開，記住的電視能自動找回；投放 MP3。
