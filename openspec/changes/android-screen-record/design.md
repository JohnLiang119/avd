## 決策

### D1 MediaProjection + MediaRecorder
MediaRecorder 的 Surface 輸入直接接 VirtualDisplay，由硬體編碼器輸出 MP4，省電且不需額外相依。

### D2 前景服務型別 mediaProjection，且先授權再 startForeground
Android 14 起，`mediaProjection` 型別的前景服務必須在使用者同意授權**之後**才能啟動；
因此流程為：外掛開系統授權視窗 → 取得結果 → 啟動服務 → 服務先 `startForeground` 再 `getMediaProjection`。
Android 14 起建立 VirtualDisplay 前必須先對 MediaProjection 註冊 Callback，否則拋 SecurityException。

### D3 存到 MediaStore（Movies/AVD）
API 29+ 以 `MediaStore.Video` 寫入 `Movies/AVD`，錄製期間 `IS_PENDING=1`，完成後設為 0，相簿才會看到；
失敗時刪掉半成品。API 24–28 退回 App 專屬的外部 Movies 目錄（不需儲存權限）。

### D4 狀態由原生端持有
錄影在前景服務裡進行，畫面（外掛）可能被銷毀；`ScreenRecordManager` 持有狀態，重新開啟 AVD 時以 `getStatus` 取回，
前端據 `startedAt` 自行計時。

### D5 停止即使失敗也要收尾
`MediaRecorder.stop()` 在幾乎沒有畫面時會拋 RuntimeException（錄得太短）。此時刪除該檔並回報「錄影時間太短」，
不留下壞檔；所有資源（VirtualDisplay、MediaRecorder、MediaProjection）一律在 finally 釋放，服務隨之結束。

### D6 開始倒數在服務內進行
授權視窗關閉後，服務先以「即將開始」通知進入前景，倒數結束才 `getMediaProjection` 並開始錄影；
倒數中按停止（通知的「取消」或主畫面按鈕）MUST 放棄且不產生任何檔案。
倒數狀態（`countdown`、`startsAt`）由原生端回報，前端據此顯示「倒數 N」。

### D7 時長上限由服務計時
上限以主執行緒 Handler 延遲任務實作，在開始錄影成功後才排程；任何結束路徑（手動停止、被系統停止、失敗）都要取消該任務。
時間到走與手動停止相同的收尾流程，狀態附 `autoStopped=true`。原生端再夾一次範圍（上限 0–12 小時、倒數 0–30 秒），不信任前端傳值。

### D8 錄聲音：只錄麥克風，由 MediaRecorder 一併編碼
`MediaRecorder.AudioSource.MIC` + AAC 與視訊同一個 MP4，不需自行合流。錄音時前景服務型別必須同時含 `microphone`
（Manifest 宣告 `mediaProjection|microphone`，並加 `FOREGROUND_SERVICE_MICROPHONE`、`RECORD_AUDIO`；API 30 起 `startForeground` 帶型別）。
麥克風權限只在使用者開啟選項時請求；被拒時不阻擋錄影，原生端以 `audio=false` 回報，前端提示「這次只錄畫面」。
手機內部播放的聲音需要 AudioPlaybackCapture 加自行編碼，不在本次範圍。

### D9 錄網頁影片：虛擬螢幕 + Presentation，先錄影再播放（背景進行）
先前版本以全螢幕橫向 Activity 開網頁並錄真實螢幕，錄影期間手機被占滿、不能用別的 App；改為在背景的虛擬螢幕上播放：
`WebRecordService`（前景服務，型別 `mediaPlayback`，錄麥克風時加 `microphone`）建立 1920×1080、2x 密度的 `VirtualDisplay`
（旗標 `PRESENTATION | OWN_CONTENT_ONLY`），其 Surface 就是 `MediaRecorder` 的輸入；網頁放在該螢幕的 `Presentation` 視窗裡。
錄的不是真實螢幕，所以**不需要 MediaProjection 授權**，使用者可以照常使用手機。
順序為：載入網頁 → 腳本回報找到 video（`ready`）→ `recorder.start()` → 呼叫 `video.play()`
（`mediaPlaybackRequiresUserGesture=false`），開頭不會漏。失敗（找不到影片、沒開始播放、無法建立虛擬螢幕）一律刪除半成品，不留壞檔。
結束由 `ended`（含廣告防誤判）、時長上限或停止鈕觸發；存檔後以通知告知。外掛與服務共用 `ScreenRecordManager`（多監聽者，含「準備中」狀態），
輸出檔的建立與收尾抽成 `RecordOutput` 與螢幕錄影共用。腳本以 `AvdRec` 橋接回報，網址只接受 http／https。
風險：Presentation 與虛擬螢幕在各家手機（尤其是廠商改過的系統）上的行為不一，需實機驗證；若手機不支援，會提示「這支手機無法背景錄製網頁」。

### D10 自動點播放鈕：精確比對白名單，不點任何付費或安裝相關按鈕
虛擬螢幕上沒有人能點，網站要求先點才播放時（優酷手機版的「點擊試看」），由腳本代點。比對採**整段文字完全相等**的白名單
（去掉空白後 ≤8 字，且元素可見），而非「包含某些字」，所以「免廣告看全片」「開通會員」「下載APP」不會被誤點。
最多嘗試 8 次，偶數次改為先派送 touch 事件再 click（有些 H5 播放器聽 touch）。
點擊後影片可能已開始播放，因此 `__avdPlay` 發現影片已在播放時立刻回報 `playing`，免得等不到 `playing` 事件而逾時。

### D11 即時預覽：定時擷取縮圖，不影響錄影
VirtualDisplay 只能有一個 Surface（已給 MediaRecorder），所以不另開第二路輸出，而是每秒對網頁視窗擷取一張縮圖：
優先用 `PixelCopy`（含影片圖層，API 26+），失敗或不支援時退回 `WebView.draw`（影片區可能是黑的，但頁面其餘部分仍看得出載入到什麼）。
縮成 480×270、JPEG 品質 55（約 20–30 KB），以獨立的 `recordPreview` 事件傳給畫面，**不放進狀態**，免得每次查狀態都帶一大段圖片。
畫面不可見（`visibilitychange`）時由前端呼叫 `setPreview({enabled:false})`，服務便不擷取。前端只接受 JPEG data URL。
階段文字由服務經 `ScreenRecordManager.onStage` 更新（載入、已點擊、找到影片、播放中、重試、存檔），並隨狀態事件送出。
預覽擷取失敗不得影響錄影；預覽是否黑畫面只反映縮圖擷取方式，不代表錄影檔內容。

### D12 預覽圖可點：使用者幫背景網頁點
實機回報：影片元素已預載，但「點擊試看」仍在畫面上，影片不會播。原因是 D10 的自動點擊在「找到影片」後就停止（`bound` 為真），而
影片元素在按鈕被點之前就存在。修正：改為**直到真的 `playing` 才停止**（`started` 旗標），並放寬比對為「含試看」且排除付費／安裝字樣。
自動點擊改成奇數次由原生端對 WebView 派送真實觸控（`tapAt` 事件帶相對座標），偶數次才用 JS click，避免單一方式被播放器忽略。
自動點不到時，使用者可直接點預覽圖：前端把點擊換成 0..1 相對座標（預覽與虛擬螢幕同為 16:9），經 `tapPreview` 由
`WebRecordService` 對 WebView 派送 DOWN／UP 觸控事件。等待播放的逾時由 30 秒放寬為 120 秒，留給人工點擊的時間。

### D13 已錄影片清單：查 MediaStore，播放交給系統播放器
網址列旁的「錄影檔」鈕開啟清單，列出 Movies/AVD 裡 AVD 錄的檔（名稱 `AVD…`，新到舊），每列顯示長度、大小、時間。
API 29+ 以 MediaStore 查詢（本 App 自己建立的項目不需儲存權限）；API 24–28 讀 App 專屬外部 Movies 目錄，播放走 FileProvider。
播放用 `ACTION_VIEW` 交給手機的影片播放器（WebView 讀不了 content://，自己做播放器不划算）。
播放與刪除只接受**清單裡出現過的 id**，避免成為任意檔案的讀取／刪除入口。刪除前先確認；重裝 App 後舊檔不再屬於本 App，
系統會拒絕刪除，此時提示使用者到相簿或檔案管理員刪除。新錄好的影片在清單開著時自動出現。

### D14 播放後藏掉蓋在影片上的封面層
實機錄出的影片只有最上方一小條在動，下方是網頁的封面圖、標題與時長（靜止）。影片雖已撐滿視窗，但封面層在別的堆疊情境裡，
`z-index` 再大也蓋不過。做法：影片真的開始播放後，每 0.7 秒用 `elementFromPoint` 在畫面 4×4 格點取樣，
最上層若不是影片（也不是影片的祖先），就設 `visibility:hidden` 與 `pointer-events:none`，直到影片成為最上層。
播放前不藏，免得誤藏還沒點的「點擊試看」。

### D15 內部音訊（手機播放的聲音）：AudioPlaybackCapture＋事後合併，不動影片管線
MediaRecorder 只能錄麥克風，所以內部音訊走另一條路：`AudioPlaybackCaptureConfiguration`（API 29+，需 RECORD_AUDIO 與 MediaProjection），
以 `AudioRecord` 讀 PCM（44.1 kHz 立體聲）→ `MediaCodec` AAC → 暫存 `.m4a`。影片仍由原本的 MediaRecorder 錄（無聲、寫暫存檔），
結束時 `Mp4Mux` 用 `MediaExtractor`＋`MediaMuxer` 把兩者**不重新編碼**地合併進最終 MP4（MediaStore 的檔案描述元）。
好處是影片管線完全不動；代價是多一個暫存檔與結束時的合併時間。合併失敗就退回「不含聲音的影片」，不丟畫面。
對時：音訊先於影片開始，記下兩者開始時間差，合併時把音訊平移並丟掉影片開始前的部分。
聲音來源三選一：不錄／麥克風（原做法，MediaRecorder）／內部音訊。內部音訊在 API 29 以前降級為不錄並提示。
螢幕錄影擷取整支手機的媒體聲音；網頁錄影只擷取本 App 自己的播放（`addMatchingUid`），不會錄到別的 App 的聲音。
網頁錄影原本不需要螢幕擷取授權；選內部音訊時需要一次授權（只用來擷取播放聲音，不建立螢幕鏡像），服務前景型別加 `mediaProjection`。
「錄製時靜音」：開始時把媒體音量調成 0、結束時還原；原音量先存 SharedPreferences，程序被殺後下次啟動也會還原。
僅內部音訊可用（麥克風模式靜音會把聲音錄沒）。依 Android 的設計，環回擷取走獨立的音量，通常不受喇叭音量影響，但各家手機行為未實機驗證。

### D16 授權視窗固定為整個螢幕
實機回報：選內部音訊錄網頁時會出現系統的「錄製或投放內容」視窗，預設是「分享單一應用程式的畫面」。內部音訊與螢幕錄影都需要整個螢幕的投影，
選單一 App 時，那個 App 一關投影就停。Android 14 起改用 `createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())`，
視窗不再提供範圍選項。這個視窗是系統規定、每次錄影都會出現，沒有辦法略過；選「不錄聲音」或「麥克風」就不需要。

### D17 錄製時靜音：鎖住媒體音量，不隨使用者調整
實機回報：把音量調大時，錄製中仍有聲音跑出來。只在開始時設一次 0 不夠，改成**鎖住**：開始時設 0（讀回不是 0 就再用靜音旗標），
錄製期間監聽 `android.media.VOLUME_CHANGED_ACTION`，媒體音量一變立刻壓回 0，另外每 0.25 秒檢查一次當保險。
手機若仍不接受，預覽的階段文字會提醒使用者手動調低。代價：媒體音量是全機共用的，錄製期間其他 App 的媒體聲音也會靜音；結束後還原。
內部音訊走獨立的擷取路徑（環回混音），依 Android 設計不受喇叭音量影響，所以檔案仍有聲音；各家手機行為待實機驗證。

### D18 靜音鎖定改為可選；網頁影片可指定起始秒數續錄
**靜音**：媒體音量是全手機共用的，沒有「只靜音 AVD 網頁聲音」的公開 API（環回擷取不受音量影響，所以檔案有聲音；但喇叭端與其他 App 同一個串流）。
實機回報鎖住音量會壓住使用者自己調音量，所以拆成兩個開關：「錄製時手機靜音」只在開始時設 0、結束還原，不干涉使用者；
「錄的時候鎖住音量」才會持續壓回 0。要真正只靜音網頁、其他 App 照常，只剩在網頁內用 Web Audio 截取一途，受網站 CORS 限制，尚未做。
**續錄**：網頁錄影若中途失敗，設定「網頁影片從第幾秒開始」（秒數或 分:秒），重錄時腳本在影片載入後 `currentTime = 起始秒`，再播放。
只在影片長度大於「起始秒＋3 秒」時才跳，所以短的前貼廣告不會被誤跳；跳了之後回報 `seeked`，階段文字顯示「已跳到第 N 秒」。
存檔成功後自動清空起始秒數，免得下次忘了而從中間開始。兩段檔案的合併不在本次範圍。

### D19 已錄影片投影到電視：沿用既有投放流程
錄影檔清單每列新增投影鈕（Android）。播放地址就是清單項目的 `content://` URI，既有的 `CastMediaServer` 本來就用 `ContentResolver` 讀取，
所以不必改原生端；前端把錄影檔包成「地址＋標題」交給既有的 `castVideo`，因此記住的電視、找不到時重新搜尋、投放控制面板（暫停、進度、音量）全部沿用。
點投影後先關掉清單，控制面板才看得到。電視需支援 Chromecast 協定（小米電視內建）並與手機在同一網路。
