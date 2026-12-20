## D1 協定（版本 3）

- 交握：電視回 `proto: 3`、`audio: true`。手機只對 `audio` 為 true 的接收端送聲音。
- `AUDIO_CONFIG`（型別 7）：`[取樣率 4B][聲道數 1B][AAC AudioSpecificConfig]`，每次開始擷取送一次。
- `AUDIO`（型別 8）：`[PTS 微秒 8B][AAC 原始封包]`。
- 舊版接收端遇到未知型別本來就略過，不受影響。

## D2 手機擷取

- `AudioPlaybackCaptureConfiguration`（同一個 MediaProjection），比對 USAGE_MEDIA、GAME、UNKNOWN。
- PCM 16-bit 48 kHz 立體聲 → MediaCodec AAC-LC 128 kbps；單一執行緒讀 PCM、送編碼器、取輸出。
- PTS 以開始時間加已讀取樣本數計算（與影像同為單調時鐘）。
- 連上電視才開始、中斷即停止，不連線時不耗電。
- Android 14 起在前景服務中錄音需要 microphone 類型：已允許錄音時以 `mediaProjection|microphone` 啟動前景服務，
  未允許時只用 `mediaProjection`（否則系統拒絕啟動）。

## D3 送出佇列

- 聲音訊息獨立計數，佇列中超過 25 個（約 0.5 秒）就丟掉新的聲音封包；網路壅塞清影格時一併清掉聲音。

## D4 電視播放

- `AudioPlayer`：自己的執行緒與佇列（上限 12 個封包，約 0.25 秒，超過清空），
  MediaCodec AAC 解碼後寫入 AudioTrack（USAGE_MEDIA、串流模式、低延遲）。
- 收到就播，不依 PTS 等待；連線結束時釋放。每秒統計另印一行「音訊 in= drop=」。
