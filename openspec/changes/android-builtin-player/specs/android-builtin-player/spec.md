## Purpose

讓 Android 版在 App 內播放下載的影音。

## ADDED Requirements

### Requirement: 背景播放
系統 SHALL 在螢幕關閉或切到其他畫面時繼續播放聲音，並在通知列提供暫停控制。

#### Scenario: 關閉螢幕
- **WHEN** 播放中關閉螢幕
- **THEN** 聲音繼續

#### Scenario: 播放影片時按返回鍵
- **WHEN** 支援子母畫面的裝置上，使用者在播放頁面按返回鍵
- **THEN** 影片縮成小視窗繼續播放，App 其他功能可使用

#### Scenario: 關掉小視窗
- **WHEN** 使用者關閉小視窗
- **THEN** 播放停止

### Requirement: 隱藏到背景
系統 SHALL 在播放頁面提供「隱藏」，收起播放頁並讓聲音在背景繼續（電視除外）。

#### Scenario: 按下隱藏
- **WHEN** 使用者按「隱藏」
- **THEN** 回到 App 主畫面、不開小視窗、聲音繼續，由通知列可回到播放頁

### Requirement: App 內播放
系統 SHALL 以內建播放頁面開啟下載結果，並提供改用外部播放器的方式。

#### Scenario: 按下播放
- **WHEN** 使用者按下某筆下載結果的播放鈕
- **THEN** App 以全螢幕播放頁面播放，可暫停、拖曳與調整速度

#### Scenario: 再次開啟
- **WHEN** 使用者中途離開後再次播放同一個檔案
- **THEN** 從上次的位置繼續；若上次接近開頭或結尾則從頭播放
