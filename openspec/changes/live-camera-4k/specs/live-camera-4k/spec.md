## ADDED Requirements

### Requirement: 經熱點送 4K 鏡頭畫面
接收端 SHALL 在交握回報硬體解碼器可解的最大尺寸（`maxDecode`）。
接收端可解 3840x2160 時，手機「鏡頭」SHALL 提供 1080p／4K 切換，預設 1080p；錄影檔 MUST 維持 1080p。

#### Scenario: 切到 4K
- **WHEN** 接收端回報 maxDecode 3840x2160，使用者按「4K」且手機支援 4K 即時編碼
- **THEN** 送到電視的畫面改為 3840x2160，狀態列顯示「電視：<名稱>　送出 3840×2160 @<幀率>」

#### Scenario: 手機不支援 4K
- **WHEN** 手機的硬體編碼器或鏡頭給不出 3840x2160
- **THEN** 維持或退回 1080p，提示「此手機不支援 4K，已改用 1080p」

#### Scenario: 接收端不支援 4K
- **WHEN** 接收端沒有回報 maxDecode，或小於 3840x2160
- **THEN** 不顯示 4K 切換鈕

### Requirement: 接收端量測紀錄
接收端 SHALL 以 TAG `AvdTvReceiver` 記錄解碼器名稱與格式、每秒統計（收到、輸出、丟棄影格數與 Kbit/s）、
收到關鍵影格的送出時間與延遲；解碼器例外與輸出停滯 MUST 以錯誤等級記錄完整訊息。

#### Scenario: 串流中
- **WHEN** 手機持續送出畫面
- **THEN** 電視每秒記錄一行「統計 fps_in=… fps_out=… drop=… kbps=…」
