## Why

使用者的 F8 手機與小米電視在同一個區網（主要情境是 F8 分享 4G 熱點、電視連上 F8），希望 AVD 已下載的影片能**交給電視自己播放**：
電視直接向手機讀取影片檔、用自己的播放器解碼，而不是鏡像手機畫面。這樣畫質不會因鏡像壓縮而變差，
投放後手機可以鎖螢幕或做別的事，也比較省電。

現有的「投送到 TV」（`pushListToTv`）前提是電視也要安裝 AVD 與 VLC，而且電視端的快傳伺服器必須一直在背景執行；
小米系統容易清除背景程式，不符合這次的需求。

## 電視支援的投放協定（已實測）

使用者在 F8 上實測（電視 `MiTV-MSSP3`，Android TV 9，2026-12-12）：

- **Google Cast（Chromecast）：支援**。內建 `com.google.android.apps.mediashell`；從 F8 熱點介面以 SSDP 搜尋，
  電視以 `Chromecast/1.6.18` 回應（DIAL 服務，描述檔在 `:8008/ssdp/device-desc.xml`）；8008、8009 埠皆開啟。
- **DLNA：不支援**。搜尋 `MediaRenderer` 沒有任何回應，系統也沒有小米投屏或樂播等接收端。

故本提案改採 **Google Cast**，以電視內建的 Chromecast 接收端播放（原提案為 DLNA，change 名稱由 `dlna-cast` 改為 `cast-to-tv`）。

## What Changes

- **新增「投到電視」按鈕**：本機已下載項目的播放鍵（`playVideo` 中屬於本機清單的 2 處；另外 2 處是別台裝置推送來的「Remote」清單，不加）
  旁多一顆投放鈕，僅在 Android 手機版顯示（電視模式不顯示）。
  原本的播放鍵維持在手機上播放，行為不變。
- **第一次投放時搜尋並選擇電視**：以 SSDP（DIAL）搜尋區網內的 Chromecast 裝置並列出名稱，選定後記住；
  之後按投放鈕直接投。對話框內可「更換電視」重新搜尋，也可手動輸入電視 IP。
- **投放方式**：手機啟動一個**只服務這一個檔案**的串流服務（網址含隨機權杖、支援 Range 讓電視拖曳進度），
  再透過 Cast 協定請電視開啟 Google 的「預設媒體接收器」（Default Media Receiver）並載入這個網址。
- **投放控制面板**：顯示電視名稱、影片標題、播放進度，提供「暫停／繼續」與「停止」。
- **投放期間保持串流**：以前景服務維持串流與網路不中斷；使用者按停止、或電視端已結束播放時，關閉串流服務並讓權杖失效。
- **錯誤處理**：找不到電視、連線失敗、電視無法播放（例如不支援的格式）時，顯示原因並寫入既有的錯誤紀錄。

## Capabilities

### New Capabilities
- `cast-to-tv`: 將已下載的影片／音訊投放至區網內的 Chromecast 電視，由電視內建播放器直接串流播放。

### Modified Capabilities
<!-- 無：原本的播放鍵與「投送到 TV」功能都不變。 -->

## Impact

- 新增 Java（`android/app/src/main/java/com/mattpocock/avd/`）：
  - `CastDiscovery`：SSDP（DIAL）搜尋與裝置描述檔解析。
  - `CastChannel`：Cast 協定連線（TLS 連電視 8009 埠、訊息封包編解碼、心跳）。
  - `CastSession`：啟動預設媒體接收器、載入媒體、播放／暫停／停止、查詢狀態。
  - `CastMediaServer`：只服務目前投放檔案的串流伺服器（沿用既有的 NanoHTTPD 依賴）。
  - `TvCastManager`／`CastService`：投放的生命週期與前景服務（通知列可停止）。
  - `TvCastPlugin`：提供給前端呼叫的 Capacitor 外掛，於 `MainActivity` 註冊。
- `AndroidManifest.xml`：新增 `CHANGE_WIFI_MULTICAST_STATE`（F8 以 Wi-Fi 用戶端連線時，SSDP 搜尋需要）。
- `src/App.vue`：投放鈕、選擇電視對話框、投放控制面板。
- `src/services/visualLanguage.ts`：新增投放（▭）與暫停（‖）的動作字元並補測試。
- `src/services/tvCast.ts`：外掛封裝與純函式（找回記住的電視、時間格式化），並補 vitest。
- **不新增任何第三方函式庫**，也不需要 Google Play 服務。
- 不影響 Windows（Tauri）版本、下載流程與既有的快傳伺服器。

## 前置確認（實作前完成）

1. ~~電視支援哪種協定~~：已確認為 Chromecast（見上）。
2. ~~可行性實測~~：**已通過**（2026-12-12）。F8 為熱點主機（`10.174.50.221`），以 pychromecast 連電視
   `10.174.50.203`、啟動預設媒體接收器 `CC1AD845`，載入手機上以支援 Range 的 HTTP 伺服器提供的 54 秒 MP4：
   2 秒內開始播放、30 秒內無卡頓；以指令快轉至 28.7 秒後電視直接送出 `Range: bytes=5046272-` 從中段讀取，
   電視回報 `supports_seek=True`。尚未確認遙控器左右鍵能否控制預設媒體接收器，留待實機驗證。

## 非目標 (Non-goals)

- 不做畫面鏡像。
- 不做字幕、連續播放（播放清單）、在手機上拖曳進度（可用電視遙控器操作）。
- 不做轉碼：電視不支援的格式直接回報錯誤。預設媒體接收器支援 MP4（H.264／AAC）、MP3、WebM，
  AVD 預設下載的 MP4 可直接播放；MKV 不在官方支援之列。
- 不使用 Google 官方 Cast SDK（見 design.md D1）。
- 不支援 Windows 版。

## 風險 (Risks)

- **R1 非官方實作 Cast 協定**：Cast 的通訊協定沒有公開規格，本提案參考社群長年使用的實作
  （VLC、pychromecast、node-castv2）。協定十多年未有破壞性變更，但若 Google 日後更改，需跟著調整。
- **R2 熱點模式的網路介面**：F8 當熱點主機時，SSDP 搜尋與串流網址都必須走熱點介面。現有的 `getLocalIpAddress`
  只取第一個 IPv4 位址，可能取到 4G 行動網路的位址；新功能改為依電視的 IP 挑選同一網段的本機位址（見 design.md D4）。
- **R3 手機休眠**：投放期間手機是檔案來源，休眠會讓電視斷線；以前景服務加 WakeLock／WifiLock 維持。
- **R4 區網內的存取**：串流網址只對應目前投放的那一個檔案，含隨機權杖，停止後立即失效；
  不使用會列出全部檔案的快傳伺服器。
- **R5 TLS 憑證**：Chromecast 的 8009 埠使用自簽憑證，連線時必須略過憑證驗證（所有第三方實作皆同）。
  僅限這條連往區網電視的連線，不影響 App 其他網路連線。
