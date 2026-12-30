## ADDED Requirements

### Requirement: 電視只在閒置時跳出安裝畫面
TVReceiver 自動更新 SHALL 只在螢幕亮著、不在螢幕保護、沒有手機投放、沒有聲音在播放、
且前景是桌面或 TVReceiver 自己的畫面，並且以上狀態已連續維持至少 3 分鐘時，才開啟系統安裝畫面；
無法判斷前景 App 時 MUST 視為不閒置，只有 TVReceiver 自己的畫面開著滿 3 分鐘時才可開啟；
有新版等待安裝時 SHALL 約每 60 秒重新判斷一次。

#### Scenario: 在其他 App 看影片
- **WHEN** 新版已下載，前景是 Netflix 或 YouTube
- **THEN** 不跳出安裝畫面

#### Scenario: 回到桌面
- **WHEN** 新版已下載，使用者回到桌面並停留超過 3 分鐘，沒有聲音在播放
- **THEN** 跳出安裝畫面

#### Scenario: 剛回到桌面
- **WHEN** 使用者剛從影片 App 回到桌面不到 3 分鐘
- **THEN** 不跳出安裝畫面

#### Scenario: 剛喚醒電視
- **WHEN** 電視停在桌面很久，螢幕保護剛結束或螢幕剛亮不到 3 分鐘
- **THEN** 不跳出安裝畫面

### Requirement: 同一版只詢問一次
使用者在安裝畫面按「取消」或返回後，TVReceiver MUST NOT 再為同一版自動開啟安裝畫面；
使用者按 Home 或切到其他 App 離開安裝畫面時 SHALL 視同取消；
安裝畫面仍在前景等待時 MUST NOT 再開第二個安裝畫面；較新的版本發布後 SHALL 可再詢問一次。

#### Scenario: 按取消
- **WHEN** 使用者在 v1.0.201 的安裝畫面按「取消」
- **THEN** 之後不再為 v1.0.201 跳出安裝畫面，v1.0.202 發布後才會再跳

#### Scenario: 按 Home
- **WHEN** 安裝畫面開著，使用者按 Home 回到桌面超過 30 秒
- **THEN** 視同取消，同一版不再跳出

### Requirement: PrimeKey 內容沒變時不更新
Release 的 PrimeKey 版號較新時，TVReceiver SHALL 比對下載的 APK 與已安裝的 APK；
除了版號與簽章以外內容完全相同時 MUST NOT 要求更新；無法比對時 SHALL 視為有變。

#### Scenario: 只有版號不同
- **WHEN** Release v1.0.201 的 PrimeKey 與已安裝的 v1.0.200 只有版號與簽章不同
- **THEN** 不跳出 PrimeKey 的安裝畫面，PrimeKey 維持 v1.0.200

#### Scenario: 程式有改
- **WHEN** Release 的 PrimeKey 的 classes.dex 或宣告的權限與已安裝的不同
- **THEN** 照常要求更新

### Requirement: 以 adb 廣播開關自動更新
TVReceiver SHALL 接受 `com.mattpocock.avd.tvreceiver.AUTO_UPDATE` 廣播（發送端需有 DUMP 權限），
`enabled` 為 false 時停止自動檢查、下載與跳出安裝畫面，為 true 時恢復，設定 MUST 在重開機後保留；
`CHECK_UPDATE` 廣播 SHALL 立即檢查並安裝，不受關閉、已取消與閒置條件限制。

#### Scenario: 關閉
- **WHEN** 執行 `am broadcast -a com.mattpocock.avd.tvreceiver.AUTO_UPDATE --ez enabled false`
- **THEN** 回覆「自動更新：已關閉」，之後發布新版也不跳出安裝畫面

#### Scenario: 關閉時手動更新
- **WHEN** 自動更新已關閉，執行 `am broadcast -a com.mattpocock.avd.tvreceiver.CHECK_UPDATE`
- **THEN** 檢查並跳出安裝畫面
