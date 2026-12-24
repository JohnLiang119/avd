## Purpose

讓 Android 9 以下的裝置能把下載結果存到公用資料夾。

## ADDED Requirements

### Requirement: 舊版 Android 儲存下載結果
系統 SHALL 在 API 28 以下於下載前取得儲存權限，並將結果寫入公用的 Movies 或 Music 資料夾。

#### Scenario: 使用者允許權限
- **WHEN** 使用者在 API 28 以下裝置下載並允許儲存權限
- **THEN** 檔案出現在 Movies 或 Music（含指定子資料夾）

#### Scenario: 使用者拒絕權限
- **WHEN** 使用者拒絕儲存權限
- **THEN** 下載不開始，並顯示需要儲存權限的訊息
