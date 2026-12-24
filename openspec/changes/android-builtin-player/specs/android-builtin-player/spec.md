## Purpose

讓 Android 版在 App 內播放下載的影音。

## ADDED Requirements

### Requirement: App 內播放
系統 SHALL 以內建播放頁面開啟下載結果，並提供改用外部播放器的方式。

#### Scenario: 按下播放
- **WHEN** 使用者按下某筆下載結果的播放鈕
- **THEN** App 以全螢幕播放頁面播放，可暫停、拖曳與調整速度

#### Scenario: 再次開啟
- **WHEN** 使用者中途離開後再次播放同一個檔案
- **THEN** 從上次的位置繼續；若上次接近開頭或結尾則從頭播放
