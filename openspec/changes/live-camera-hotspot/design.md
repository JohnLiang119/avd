## Decisions

### D1 電視端是獨立的小 App，不是完整 AVD
完整 AVD 含 yt-dlp／ffmpeg 等 arm64 原生函式庫，裝不上 32 位元電視。接收端只需要 Socket、MediaCodec、TextureView，
純 Java 即可，APK 小、沒有 ABI 限制。與 AVD 同一把簽章、同一個版號，由同一個工作流程編譯並附在 Release。

### D2 傳輸：TCP＋自訂封包，手機連電視
- 電視（接收端）監聽 8765 埠；手機主動連線。F8 已實測此方向可通。
- 手機先送 8 位元組開頭標記 `AVDCAM01`；電視驗證後回一行 JSON（名稱、螢幕寬高），標記不對就關閉連線。
- 之後手機送訊息：`[型別 1B][長度 4B 大端序][內容]`。型別：FORMAT（JSON：寬、高、旋轉角度、是否鏡像）、
  CONFIG（編碼器的 SPS/PPS）、FRAME（`[旗標 1B][PTS 8B][H.264 資料]`）、STATE（JSON：是否錄影）、PING、BYE。
  單一訊息上限 8 MB，超過視為錯誤並斷線。
- 格式與讀寫、畫面轉正計算放在 `android/camstream`，兩個模組共用同一份原始碼並以 JUnit 測試。

### D3 低延遲
- 手機：MediaCodec 以 Surface 當輸入，H.264 Baseline（不產生 B 影格、解碼端不需重排），每秒一個關鍵影格，
  `KEY_PRIORITY=0`（即時）、`KEY_REPEAT_PREVIOUS_FRAME_AFTER`（畫面靜止也持續送）。位元率約 寬×高×30×0.1。
- 送出佇列有上限：積了超過 0.5 秒或 2 MB 時，丟掉佇列中尚未送出的影格並要求下一個關鍵影格。
- 電視：收到就送進硬體解碼器，另一條執行緒一有輸出就立即顯示，不依時間戳排程。電視是 API 28，沒有 KEY_LOW_LATENCY 可用。
- 只用硬體解碼器（F8：軟體解碼 1080p 跟不上）；同時只能開一個，換格式時先釋放再建立。

### D4 方向
手機的 CameraX Preview targetRotation 設為手機實際方向（與 v1.0.165 D3 相同），編碼器拿到的是感光元件原始方向的影格，
FORMAT 帶上 CameraX 的 rotationDegrees 與「是否前鏡頭」。電視用 TextureView.setTransform：
先把影格縮放成「轉向後剛好放進螢幕」的大小，以中心旋轉 rotationDegrees，前鏡頭再左右鏡像。手機轉向時重送 FORMAT，電視即時更新。

### D5 手機尋找接收端
優先順序：上次投放影片用的電視（前端傳入）→ 手機各網路介面的同一個 /24 網段逐一嘗試（32 條執行緒、每個 400 ms 逾時），
第一個回應正確 JSON 的就是接收端。未連上時每 3 秒重試。投屏（Presentation）優先於熱點；都沒有時鏡頭畫面留在手機。

### D6 電視端的啟動
接收端以前景服務常駐監聽，開機時由 BOOT_COMPLETED 啟動（小米電視若限制自啟動，需手動開一次）。
連線進來時服務直接開啟全螢幕畫面（Android 9 允許前景服務開啟 Activity）。使用者在電視上按返回或回到主畫面時斷線，手機改回顯示在手機上。

### D7 Release 與更新檢查
- 接收端 APK 命名 `TVReceiver_<版號>.apk`，簽章檢查沿用；Release 建立時只附 AVD 安裝檔與 MSI，建立後再上傳接收端。
- 舊版 App 的更新檢查取「第一個 .apk」，接收端排在後面就不會被選到；新版改為明確挑 `AVD_` 開頭的 APK（純函式 `pickUpdateAsset`）。

## Risks
- 實際延遲、小米電視是否允許開機自啟動與背景開啟畫面，都要實機確認。
- 前鏡頭的鏡像與各角度的轉正依各手機 CameraX 回報為準，需實機確認四個方向。
- 手機同時跑預覽編碼與錄影（兩路 1080p），較舊手機可能較耗電發熱。
