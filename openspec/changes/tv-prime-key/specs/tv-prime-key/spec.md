## ADDED Requirements

### Requirement: Prime 鍵單按與雙按
「Prime 鍵對應」的無障礙服務 SHALL 攔截 keyCode 191 的所有按鍵事件（按下、長按重複、放開）並吃掉，
其他按鍵 MUST 放行。放開後 300 ms 內沒有第二下 SHALL 開啟 SmartTube；300 ms 內第二次放開 SHALL 立即開啟 HGTV。
判定後計數歸零，第三下為新一輪的第一下。

#### Scenario: 單按
- **WHEN** 使用者按一下 Prime Video 鍵
- **THEN** 約 0.3 秒後 SmartTube（org.smarttube.stable）到前景，logcat 沒有 START com.amazon.amazonvideo.livingroom

#### Scenario: 雙按
- **WHEN** 使用者在 0.3 秒內按兩下
- **THEN** HGTV（com.hgtv.star）到前景

#### Scenario: 連按 5 下
- **WHEN** 使用者快速連按 5 下
- **THEN** 依序判定為雙按、雙按、單按，服務不崩潰

#### Scenario: 其他按鍵
- **WHEN** 使用者按方向鍵、返回鍵或其他按鍵
- **THEN** 服務不處理，按鍵照常運作

### Requirement: 目標 App 不存在時不崩潰
目標 App 沒有安裝或被停用時，服務 SHALL 以 Toast 顯示「找不到 App：名稱（套件名）」，MUST NOT 崩潰。
指定的 Activity 找不到但套件存在時，SHALL 改用該套件的桌面啟動方式。

#### Scenario: HGTV 被停用
- **WHEN** HGTV 被停用後使用者雙按
- **THEN** 顯示「找不到 App：HGTV（com.hgtv.star）」，服務仍在執行

### Requirement: 狀態畫面
桌面入口 SHALL 顯示 App 名稱、版號、無障礙服務是否已啟用（讀 Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES）
與「單按 → SmartTube　雙按 → HGTV」。畫面 SHALL 在獨立程序執行，不增加常駐服務程序的記憶體。

#### Scenario: 開啟狀態畫面
- **WHEN** 使用者從電視桌面開啟「Prime 鍵對應」
- **THEN** 看到版號與「無障礙服務：已啟用」或「未啟用」

### Requirement: 不連網、不依賴第三方
App MUST NOT 宣告 INTERNET 或其他權限，MUST NOT 含原生函式庫與第三方函式庫。

#### Scenario: 檢查套件
- **WHEN** 以 aapt 或 dumpsys package 檢查 com.mattpocock.primekey
- **THEN** 沒有任何 uses-permission，APK 內沒有 lib/ 目錄

### Requirement: 隨 AVD 發布
雲端發布 SHALL 在 Release 附上 `PrimeKey_<版號>.apk`，與 AVD 同版號、同簽章；
手機 App 的更新檢查與分享 QR code MUST NOT 選到它。

#### Scenario: Release 附件
- **WHEN** 合併到 main 並建立 Release
- **THEN** Release 含 AVD APK、MSI、TVReceiver APK 與 PrimeKey APK，手機更新仍下載 AVD APK
