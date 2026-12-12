## Context

- 已下載項目以 `task.mediaUri` 記錄，Android 上通常是 MediaStore 的 `content://media/...`，少數為 `file://`。
- 現有播放鍵呼叫 `DownloadService.playVideo` → 原生端以 `ACTION_VIEW` 交給外部播放器（VLC 等）。
- 現有快傳伺服器 `LocalFileServer`（port 8080）會列出 Music／Movies 下的所有檔案，並以 `getLocalIpAddress()`
  （取第一個非 loopback 的 IPv4）組出網址。
- 使用情境有兩種：F8 與電視連同一個 Wi-Fi；或 F8 開熱點、電視連上 F8。

## Goals / Non-Goals

**Goals**：按一下就讓電視內建播放器串流播放手機上的檔案；熱點模式與一般 Wi-Fi 都能用；投放期間可暫停、繼續、停止並看到進度。

**Non-Goals**：見 proposal.md。

## Decisions

### D1 自行實作 SSDP 與 SOAP，不引入第三方 UPnP 函式庫
常見的 Java UPnP 函式庫 Cling 已停止維護且體積大。投放只需要「搜尋播放器」與 AVTransport 的少數幾個指令
（`SetAVTransportURI`、`Play`、`Pause`、`Stop`、`GetTransportInfo`、`GetPositionInfo`），自行實作約數百行，
也比較容易針對小米電視的行為調整。

### D2 獨立的串流伺服器 `CastMediaServer`
- 沿用既有的 NanoHTTPD 依賴，監聽一個隨機埠，**只**回應 `/cast/<權杖>/<檔名>`，其他路徑一律 404。
- 以 `ContentResolver.openFileDescriptor` 讀取 `content://` 或 `file://`，支援 `HEAD` 與 `Range`（回 206），
  讓電視能探測長度與拖曳進度。
- 回應附上 DLNA 標頭：`contentFeatures.dlna.org`（`DLNA.ORG_OP=01` 表示支援依位元組範圍跳轉）與
  `transferMode.dlna.org: Streaming`。部分電視少了這兩個標頭會拒絕播放或無法拖曳。
- 不重用 `LocalFileServer`：它會公開全部檔案清單，投放不需要、也不應該連帶開啟。

### D3 依電視所在網段選擇網路介面
- 搜尋時，對每個「已啟用、非 loopback、支援 multicast 的 IPv4 介面」各送一次 M-SEARCH
  （`ST: urn:schemas-upnp-org:device:MediaRenderer:1`），並記下回應是從哪個本機位址收到的。
- 投放時，串流網址使用與電視 IP **同一網段**的本機位址，而不是 `getLocalIpAddress()` 的第一個位址。
  這樣熱點模式（熱點介面）與 Wi-Fi 模式（wlan0）都能正確運作，也不會誤用 4G 行動網路的位址。

### D4 SSDP 搜尋時取得 MulticastLock
F8 以 Wi-Fi 用戶端身分連線時，Android 預設會過濾 multicast 封包，收不到電視的回應；搜尋期間取得
`WifiManager.MulticastLock`，結束即釋放。熱點主機模式下這把鎖沒有作用，但也不會造成影響。

### D5 以 DIDL-Lite 附上標題與格式
`SetAVTransportURI` 的 `CurrentURIMetaData` 帶 DIDL-Lite：`dc:title` 為影片標題，`res@protocolInfo` 為
`http-get:*:<MIME>:DLNA.ORG_OP=01`，MIME 依副檔名決定（mp4 → `video/mp4`、mp3 → `audio/mpeg` 等）。
有些電視沒有中繼資料會拒絕播放，或標題顯示為亂碼；所有文字都需做 XML 跳脫。

### D6 記住電視，但每次投放前先驗證
記住的內容為裝置的 UDN、顯示名稱與最後一次的描述檔網址。下次投放時先直接讀描述檔確認 UDN 相符；
讀不到（電視關機或 DHCP 換了 IP）就自動重新搜尋，依 UDN 找回同一台電視，找不到才請使用者重新選擇。

### D7 以輪詢取得播放狀態
投放中每秒呼叫 `GetTransportInfo` 與 `GetPositionInfo` 更新面板。電視回報 `STOPPED` 或 `NO_MEDIA_PRESENT`
且持續數秒，即視為播放結束：關閉面板與串流服務。不實作 UPnP 事件訂閱（GENA），避免手機還要多開一個回呼伺服器。

### D8 前景服務維持串流
投放期間以前景服務持有 WakeLock 與 WifiLock，通知列顯示「投放中：<標題>」並附「停止」動作。
實作時評估沿用既有的 `KeepAliveService` 或另立 `CastService`：若沿用會與下載的計數互相干擾，則另立。

### D9 純函式抽出，便於 JUnit 測試
下列邏輯寫成不依賴 Android API 的靜態方法，以 JUnit 釘住：
- 解析 SSDP 回應標頭（`LOCATION`、`USN`）。
- 從裝置描述檔 XML 找出 AVTransport 的 `controlURL`（含相對路徑轉絕對網址）。
- 組 DIDL-Lite 與 SOAP 封包（含 XML 跳脫）。
- 解析 `Range` 標頭。
- 依電視 IP 從本機位址清單挑出同網段的位址。

## UI

- 播放鍵旁的投放鈕：圖示依 `visualLanguage` 的「形狀對應動作」準則挑選單一字元，並補 `visualLanguage.spec.ts`。
- **選擇電視對話框**：搜尋中顯示轉圈；列出搜尋到的播放器名稱；找不到時顯示可能原因（不同網段、電視未開啟投屏接收）。
- **投放控制面板**（底部彈出）：電視名稱、標題、`目前時間 / 總長度`、暫停／繼續、停止、更換電視。

## 驗證計畫

1. **前置確認**：在 F8 上搜尋區網內的 DLNA 播放器，確認小米電視有回應（見 proposal.md「前置確認」）。
2. JUnit：D9 的純函式。
3. 本機：`npm run build`、`npm test`、`vue-tsc --noEmit`、`gradlew :app:compileDebugJavaWithJavac`。
4. 實機（F8 + 小米電視），兩種網路模式都要測：
   - 熱點模式：F8 開熱點，電視連 F8。
   - 同一 Wi-Fi：F8 與電視連同一台路由器。
   - 每種模式都測：搜尋 → 選擇 → 投放 MP4 → 暫停／繼續 → 在電視上拖曳進度 → 停止；手機鎖螢幕 5 分鐘仍持續播放；
     電視關機後再開，記住的電視能自動找回。
