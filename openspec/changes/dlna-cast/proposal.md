## Why

使用者的 F8 手機與小米電視在同一個區網（包括 F8 分享 4G 熱點給電視的情形），希望 AVD 已下載的影片能**交給電視自己播放**：
電視直接向手機讀取影片檔、用自己的播放器解碼，而不是鏡像手機畫面。這樣畫質不會因鏡像壓縮而變差，
投放後手機可以鎖螢幕或做別的事，也比較省電。

現有的「投送到 TV」（`pushListToTv`）前提是電視也要安裝 AVD 與 VLC，而且電視端的快傳伺服器必須一直在背景執行；
小米系統容易清除背景程式，不符合這次的需求。

## What Changes

- **新增「投到電視」按鈕**：已下載項目的播放鍵（`playVideo` 共 4 處）旁多一顆投放鈕，僅在 Android 版顯示。
  原本的播放鍵維持在手機上播放，行為不變。
- **第一次投放時搜尋並選擇電視**：以 DLNA／UPnP 的 SSDP 搜尋區網內的媒體播放器（MediaRenderer），列出名稱供使用者選擇；
  選定後記住這台電視，之後按投放鈕直接投。對話框內可「更換電視」重新搜尋。
- **投放方式**：手機啟動一個**只服務這一個檔案**的串流服務（網址含隨機權杖、支援 Range 讓電視拖曳進度），
  再以 UPnP AVTransport 的 `SetAVTransportURI` + `Play` 指令交給電視內建播放器。
- **投放控制面板**：顯示電視名稱、影片標題、播放進度，提供「暫停／繼續」與「停止」。
- **投放期間保持串流**：以前景服務維持串流與網路不中斷；使用者按停止、或電視端已結束播放時，關閉串流服務並讓權杖失效。
- **錯誤處理**：找不到電視、電視拒絕播放（例如不支援的格式）時，顯示原因並寫入既有的錯誤紀錄。

## Capabilities

### New Capabilities
- `dlna-cast`: 將已下載的影片／音訊以 DLNA 投放至區網內的電視，由電視內建播放器直接串流播放。

### Modified Capabilities
<!-- 無：原本的播放鍵與「投送到 TV」功能都不變。 -->

## Impact

- 新增 Java（`android/app/src/main/java/com/mattpocock/avd/`）：
  - `DlnaDiscovery`：SSDP 搜尋與裝置描述檔解析。
  - `DlnaRenderer`：AVTransport 的 SOAP 控制（投放、播放、暫停、停止、查詢狀態與進度）。
  - `CastMediaServer`：只服務目前投放檔案的串流伺服器（沿用既有的 NanoHTTPD 依賴）。
  - `DlnaCastPlugin`：提供給前端呼叫的 Capacitor 外掛，於 `MainActivity` 註冊。
- `AndroidManifest.xml`：新增 `CHANGE_WIFI_MULTICAST_STATE`（SSDP 搜尋需要）。
- `src/App.vue`：投放鈕、選擇電視對話框、投放控制面板。
- `src/services/visualLanguage.ts`：新增投放動作的圖示並補測試。
- 不影響 Windows（Tauri）版本、下載流程與既有的快傳伺服器。

## 前置確認（實作前必須完成）

**電視必須有 DLNA 接收功能（DMR）。** 台灣販售的小米電視多為 Google TV 版本，內建的是 Chromecast，
不一定提供 DLNA 接收。實作前先用 F8 實際搜尋確認：

- **有 DLNA 接收** → 照本提案實作。
- **只有 Chromecast** → 改用 Google Cast（Default Media Receiver）。同樣是電視自己串流播放、不是鏡像，
  串流伺服器與介面都可以沿用，只有「搜尋」與「控制」兩個元件要換；屆時修改本提案後再實作。

## 非目標 (Non-goals)

- 不做畫面鏡像。
- 不做字幕、連續播放（播放清單）、在手機上拖曳進度（可用電視遙控器操作）。
- 不做轉碼：電視不支援的格式直接回報錯誤。AVD 預設下載的 MP4（H.264）是電視普遍支援的格式。
- 不支援 Windows 版。

## 風險 (Risks)

- **R1 熱點模式的網路介面**：F8 當熱點主機時，Wi-Fi 用戶端介面是關閉的，SSDP 搜尋與串流網址都必須走熱點介面。
  現有的 `getLocalIpAddress` 只取第一個 IPv4 位址，可能取到 4G 行動網路的位址；新功能改為依電視的 IP
  挑選同一網段的本機位址（見 design.md D3）。
- **R2 電視的格式支援**：webm、mkv 能否播放取決於電視；失敗時會提示，不自動轉檔。
- **R3 手機休眠**：投放期間手機是檔案來源，休眠會讓電視斷線；以前景服務加 WakeLock／WifiLock 維持。
- **R4 區網內的存取**：串流網址只對應目前投放的那一個檔案，含隨機權杖，停止後立即失效；
  不使用會列出全部檔案的快傳伺服器。
