## MODIFIED Requirements

### Requirement: 投放前檢查聲音編碼
投放手機上的影片到電視前，系統 SHALL 判斷檔案的聲音編碼；為 E-AC-3 或 AC-3 時 MUST 不經詢問直接開始轉成 AAC，
並顯示說明、進度與取消按鈕，轉換完成後接著投放；無法判斷編碼時 MUST 照常投放。

#### Scenario: 投放 E-AC-3 的影片
- **WHEN** 使用者投放聲音為 E-AC-3 的影片
- **THEN** 不詢問，直接顯示轉換進度；轉換完成後電視開始播放且有聲音

#### Scenario: 投放 AAC 的影片
- **WHEN** 使用者投放聲音為 AAC 的影片
- **THEN** 不顯示對話框，直接投放

#### Scenario: 轉換途中取消
- **WHEN** 使用者在轉換途中按「取消」
- **THEN** 轉換停止、暫存檔刪除，原檔不變，不投放
