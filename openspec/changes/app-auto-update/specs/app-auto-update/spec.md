## ADDED Requirements

### Requirement: 手機背景自動更新
Android 版 SHALL 在「背景自動更新」開啟時，約每 15 分鐘於不計量網路以條件式查詢檢查 GitHub 最新 Release；
有較新版本時 MUST 自動下載 AVD APK，並只在 App 閒置（無可見畫面、無前景服務、15 分鐘內無鬧鐘）時提交安裝；
Android 12 以上 MUST 以免確認方式更新自己，系統要求確認時改發通知讓使用者點一下安裝。

#### Scenario: 閒置時免確認更新
- **WHEN** Android 13 手機在 Wi-Fi 下、App 不在前景，GitHub 出現 v1.0.200
- **THEN** 下一次檢查時下載並直接安裝，新版啟動後發通知「AVD 已更新到 v1.0.200」

#### Scenario: 下載中不安裝
- **WHEN** 有新版已下載，但 App 正在背景下載影片
- **THEN** 不安裝，等下一次檢查且閒置時才安裝

#### Scenario: 系統要求確認
- **WHEN** 提交安裝後系統回報需要使用者確認
- **THEN** 發通知「新版已下載，點一下安裝」，點了開啟系統確認畫面

### Requirement: 前景更新免確認與切回檢查
「立即更新」SHALL 以同一套安裝方式安裝（Android 12 以上免確認），失敗時 MUST 退回系統安裝畫面；
「開啟 App 時檢查更新」開啟時，切回 App MUST 也檢查（一分鐘內最多一次），本次開啟期間已按「稍後再說」的版本 MUST NOT 再跳出。

#### Scenario: 切回 App
- **WHEN** App 在背景時發布了新版，使用者切回 App
- **THEN** 跳出新版對話框

### Requirement: 電視接收端自動更新
TVReceiver SHALL 約每 10 分鐘檢查最新 Release，有較新的 TVReceiver 或（已安裝時）PrimeKey 就下載；
只在螢幕亮著、不在螢幕保護、沒有投放時依序（先 PrimeKey、後 TVReceiver）開啟系統安裝畫面；
使用者取消後同一版 6 小時內 MUST NOT 再跳出。

#### Scenario: 投放中不打擾
- **WHEN** 新版已下載，但手機正在投放到電視
- **THEN** 不跳出安裝畫面，投放結束後的下一次檢查才跳出
