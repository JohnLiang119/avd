## ADDED Requirements

### Requirement: 手機螢幕錄影為 MP4
Android 手機版 MUST 在主畫面控制列提供「錄影」鈕；按下後系統顯示螢幕擷取授權視窗，使用者同意後開始錄製整個螢幕。
錄影 MUST 輸出 H.264 的 MP4 檔，存到 `Movies/AVD`，檔名格式 `AVD錄影_yyyyMMdd_HHmmss.mp4`，且 MUST 能在相簿中看到。
Windows 版與電視模式 MUST NOT 顯示此按鈕。

#### Scenario: 開始錄影
- **WHEN** 使用者按下「錄影」並在系統視窗按「立即開始」
- **THEN** 系統開始錄製，通知列出現含計時與「停止」的通知
- **AND** 主畫面按鈕改顯示「■ 與已錄製時間」

#### Scenario: 使用者拒絕授權
- **WHEN** 使用者在系統授權視窗按取消
- **THEN** 系統不開始錄影，也不顯示錯誤對話框

#### Scenario: 停止並存檔
- **WHEN** 使用者按主畫面的「■」或通知列的「停止」
- **THEN** 系統結束錄影並完整寫入 MP4，以 Toast 顯示存到 `Movies/AVD` 與檔名

### Requirement: 離開 AVD 後繼續錄製
錄影 MUST 由前景服務（型別 mediaProjection）執行；使用者切到其他 App 或關閉螢幕後錄影 MUST 持續。
AVD 畫面重新開啟時 MUST 還原按鈕狀態與計時。

#### Scenario: 回到 AVD
- **WHEN** 錄影進行中使用者切到別的 App 再回到 AVD
- **THEN** 按鈕仍顯示「■」與正確的已錄製時間

### Requirement: 解析度與編碼限制
輸出寬高 MUST 為偶數；螢幕長邊超過 1920 像素時 MUST 等比縮小至 1920 以內。影格率 MUST 為 30 fps。

#### Scenario: 高解析度螢幕
- **WHEN** 螢幕為 1440×3200
- **THEN** 影片尺寸為 864×1920

### Requirement: 中斷時保留已錄內容
錄製中若使用者從系統狀態列停止分享，或系統回收投影，系統 MUST 結束錄影並保存已錄的部分；
錄得太短而無法產生有效檔案時 MUST 刪除半成品並提示「錄影時間太短」。

#### Scenario: 從狀態列停止
- **WHEN** 使用者從系統的螢幕分享提示停止
- **THEN** 已錄內容存成可播放的 MP4，按鈕恢復為「錄影」
