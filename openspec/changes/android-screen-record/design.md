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

### D9 錄網頁影片：App 內 WebView + 腳本控制，先錄影再播放
為了能「自動播放、偵測結束」，網頁必須在 AVD 自己的 WebView 裡開啟（外部瀏覽器無法控制）。`WebRecordActivity`
以 `sensorLandscape` 全螢幕開啟，避免錄出直向黑邊影片；系統列隱藏、沒有自己的控制項，免得被錄進去。
順序為：載入網頁 → 腳本回報找到 video（`ready`）→ 螢幕擷取授權 → 錄影服務回報已開始 → 才呼叫 `video.play()`
（`mediaPlaybackRequiresUserGesture=false`），這樣開頭不會漏。螢幕尺寸由活動指定給服務，不依賴服務自己查詢的旋轉狀態。
`ScreenRecordManager` 改為多監聽者（外掛與網頁錄影頁面都要聽）。結束由 `ended`（含廣告防誤判）、時長上限或返回鍵觸發，
最後以原生 Toast 顯示存檔結果（AVD 畫面在背景時 JS 事件可能收不到）。腳本以 `AvdRec` 橋接回報，網址只接受 http／https。
