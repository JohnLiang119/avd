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
