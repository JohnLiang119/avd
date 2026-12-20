## ADDED Requirements

### Requirement: 等待畫面記憶體區塊為兩欄明細
等待畫面的記憶體區塊 SHALL 分為左右兩欄：
- 左欄約 40%：狀態、可用／總量、交換區、「更新於 HH:mm:ss」。
- 右欄約 60%：「吃記憶體明細」，最多 8 筆，2 欄 × 4 列，依 MB 由大到小先填左欄再填右欄，名稱靠左、MB 靠右。

區塊 MUST NOT 顯示折線圖；原有版號、IP、解碼器等各行的位置與文字 MUST NOT 改變；區塊下緣距螢幕底至少 24 dp。

#### Scenario: 顯示明細
- **WHEN** 使用者開啟「AVD 鏡頭接收」且已授權 DUMP
- **THEN** 右欄顯示最多 8 筆「名稱　MB」，2 欄 × 4 列，數字靠右對齊；沒有「最近 60 分鐘」與折線圖

#### Scenario: 資料不足或查不到
- **WHEN** 查詢中或查不到前幾名
- **THEN** 第一格顯示「（查詢中…）」或「（無法取得）」，不顯示錯誤碼

### Requirement: 第一次開啟文字不被截斷
區塊欄寬 SHALL 由螢幕寬度與固定比例決定，與文字內容無關；文字更新後 MUST 完整顯示，只有超出欄寬時才以「…」截斷。

#### Scenario: force-stop 後第一次開啟
- **WHEN** force-stop 後啟動「AVD 鏡頭接收」，12 秒後截圖
- **THEN** 「充足」「可用 xxx MB／共 1831 MB」「交換區 xxx／199 MB」「更新於 hh:mm:ss」與明細名稱、MB 都完整

#### Scenario: 長名稱
- **WHEN** 明細包含「Google Play 服務」或查不到名稱的「com.google.android.katniss」
- **THEN** 欄寬放得下就完整顯示，放不下才在結尾以「…」截斷

### Requirement: 區塊不蓋到置中文字
區塊 MUST NOT 蓋到置中文字（標題、IP、解碼器、版號等）；空間不足時 SHALL 將區塊內文字等比例縮小（最小 0.7 倍），
置中文字的位置與字級 MUST NOT 改變。

#### Scenario: 1920×1080、density 2
- **WHEN** 電視以 960×540 dp 顯示等待畫面，區塊以 14 sp 排版會疊到版號那一行
- **THEN** 區塊字級縮小到區塊上緣在版號文字底邊之下，下緣仍距螢幕底 24 dp

### Requirement: 同一個 App 合併為一筆
同一個 App 的多個程序 SHALL 合併為一筆、MB 相加；明細與 AVDMEM01 的 `top`（最多 8 筆，名稱為套件名）MUST 使用同一份合併結果。
浮窗 MUST 維持顯示前 2 名。

#### Scenario: 背景程序
- **WHEN** dumpsys 列出 com.foo（100 MB）與 com.foo:background（30 MB）
- **THEN** 明細只出現一次 App 名稱，MB 為 130；AVDMEM01 的 top 為 ["com.foo",130]
