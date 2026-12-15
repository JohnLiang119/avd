## ADDED Requirements

### Requirement: F8 全域熱鍵切換螢幕錄影
Windows 版 MUST 在啟動後註冊全域熱鍵 F8；按下 F8 時，若目前閒置則開始錄製主螢幕，若正在錄製則停止並存檔。
熱鍵 MUST 在 AVD 視窗不在最上層時仍然有效，且 MUST 在 AVD 結束時取消註冊。Android 版與網頁開發模式 MUST NOT 註冊熱鍵或顯示錄影按鈕。

#### Scenario: 開始錄影
- **WHEN** 使用者在閒置狀態按下 F8
- **THEN** 系統開始錄製整個主螢幕
- **AND** 主畫面的錄影按鈕改為顯示「停止」與已錄製時間

#### Scenario: 停止並存成 MP4
- **WHEN** 使用者在錄製中再按一次 F8
- **THEN** 系統結束錄製並完整寫入 MP4 檔
- **AND** 以 Toast 顯示存檔的檔名

#### Scenario: F8 已被其他程式佔用
- **WHEN** 啟動時 F8 無法註冊
- **THEN** 系統以 Toast 提示「F8 已被其他程式使用，請改用錄影按鈕」
- **AND** 錄影按鈕仍可開始與停止錄影

### Requirement: 輸出為可直接播放的 MP4
錄影檔 MUST 為 H.264（`yuv420p`）視訊的 MP4，影格率 30 fps，且 MUST 含 `faststart`。
檔案 MUST 存放於「下載/AVD/錄影」，檔名格式為 `AVD錄影_yyyyMMdd_HHmmss.mp4`；資料夾不存在時 MUST 自動建立。
輸出寬高 MUST 為偶數，以符合 H.264 的限制。

#### Scenario: 檔名與位置
- **WHEN** 使用者於 2026-12-15 16:30:45 開始錄影並停止
- **THEN** 檔案存為 `下載/AVD/錄影/AVD錄影_20261215_163045.mp4`

### Requirement: 擷取方式備援
系統 MUST 優先以 ddagrab 擷取；若 ffmpeg 在開始後 3 秒內以非 0 結束，MUST 自動改用 gdigrab 重試一次。兩者皆失敗時 MUST 回到閒置並顯示 ffmpeg 的錯誤摘要。

#### Scenario: ddagrab 不可用
- **WHEN** ddagrab 因遠端桌面或沒有 GPU 而啟動失敗
- **THEN** 系統改用 gdigrab 開始錄影，使用者不需任何操作

### Requirement: 狀態保護
停止進行中（`stopping`）再按 F8 或錄影按鈕 MUST 被忽略。錄製中 ffmpeg 自行結束時，系統 MUST 回到閒置並提示錄影中斷。
AVD 視窗關閉時若仍在錄影，系統 MUST 嘗試乾淨結束錄影。

#### Scenario: 連按兩次
- **WHEN** 使用者在停止寫檔期間又按 F8
- **THEN** 系統不啟動新的錄影，也不重複送出結束指令
