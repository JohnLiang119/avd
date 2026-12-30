# 電視自動更新不打斷看電視

## Why
使用者回報 TVReceiver 自動更新的安裝畫面太常打斷看電視。檢查 v1.0.196 的做法（app-auto-update D4），原因有三：

1. **每次發布跳兩個安裝畫面**：PrimeKey 與 TVReceiver 都跟著 AVD 的版號走，版號較新就要求安裝。
   - PrimeKey 自建立以來原始碼沒有改過。
   - 實際比對 Release 的 `PrimeKey_1.0.199.apk` 與 `PrimeKey_1.0.200.apk`：23 個檔案中，
     `classes*.dex`、`resources.arsc`、`res/**` 完全相同，只有 `AndroidManifest.xml`（版號）與簽章檔不同。
2. **只在螢幕關閉、螢幕保護、手機投放時不跳**：在 YouTube、Netflix 等其他 App 看影片時照樣跳出。
3. **會重複跳**：
   - 按「取消」後 6 小時再問一次。
   - 按 Home 離開安裝畫面時系統不回報結果，10 分鐘後視為沒有回應，再開一次安裝畫面。

## What Changes
- **只在電視閒置時跳安裝畫面**：前景是桌面（或 TVReceiver 自己的畫面）且已停留 3 分鐘、沒有在播放聲音、
  沒有投放、螢幕亮著、不在螢幕保護。無法判斷前景 App 時保守處理，只在 TVReceiver 畫面開著時才跳。
- **同一版只問一次**：按「取消」或返回、按 Home 離開安裝畫面，該版都不再自動詢問；下一版才會再問。
  安裝畫面還開著沒人回應時繼續等，不重開。
- **PrimeKey 內容沒變就不更新**：下載後與已安裝的 APK 比對內容（忽略版號與簽章），相同就跳過。
- **adb 開關**：`am broadcast -a com.mattpocock.avd.tvreceiver.AUTO_UPDATE --ez enabled false` 關閉自動更新，
  `true` 重新開啟；`CHECK_UPDATE` 改為「立即檢查並安裝」，不受上述限制（螢幕關著除外）。
- 順便清掉先前重複詢問時留下、沒有結束的安裝工作階段。

## Impact
- 受影響規格：app-auto-update 的「電視接收端自動更新」（由本變更的 tv-update-quiet 取代其中的時機與重問規則）。
- 受影響程式：`TvUpdater`、`UpdateStatusReceiver`（不變）、`ReceiverActivity`、`AutoCleaner`（共用使用記錄權限判斷）、
  新增 `UpdatePolicy`、`ApkContent` 與單元測試；`AndroidManifest.xml` 加上查詢桌面 App 的宣告。
- 手機 AVD 的自動更新不受影響。PrimeKey 本身不必改。
