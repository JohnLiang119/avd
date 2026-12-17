## Context

Miracast 連線後，`DisplayManager.getDisplays(DISPLAY_CATEGORY_PRESENTATION)` 會列出無線螢幕。
App 在該螢幕上顯示 `Presentation` 時，電視改顯示 Presentation 內容，不再鏡像手機畫面。
F8 投屏時熱點會關閉，整個功能不能依賴網路。

## Decisions

### D1 原生 Activity，而非在 WebView 裡做
CameraX 需要 LifecycleOwner 與原生 View（PreviewView），Presentation 也要原生 Context。
做成獨立的 `LiveCameraActivity`（AppCompatActivity），前端只透過 `LiveCamera.open()` 開啟它。版面用程式建立，不新增 XML。

### D2 CameraX：Preview＋VideoCapture，同一個 Preview 換 SurfaceProvider
- Preview 與 VideoCapture 綁在同一個鏡頭；Preview 的 SurfaceProvider 依電視是否存在，在「電視上的 PreviewView」與「手機上的 PreviewView」之間切換。
  換 SurfaceProvider 只重建預覽的 Surface，VideoCapture 的錄影不受影響。
- 錄影以 `asPersistentRecording()` 建立（CameraX 1.7.0 的實驗 API），即使相機工作階段重建也不會被自動停止；
  只有使用者按停止、離開畫面時才明確 `stop()`。
- Preview 與錄影都選 16:9；錄影 `Quality.FHD`，不支援時往下找。電視 1920×1080 橫拿時剛好填滿。

### D3 方向：用方向感測器設定 targetRotation，PreviewView 用 COMPATIBLE（TextureView）
- 手機畫面固定直式（避免轉向時 Activity 重建中斷錄影）。以 `OrientationEventListener` 換算手機實際方向，
  設定 Preview 與 VideoCapture 的 `targetRotation`。
- PreviewView 在 COMPATIBLE 模式（TextureView）且有指定 targetRotation 時，依 CameraX 回報的 rotationDegrees 轉正畫面，
  與 PreviewView 所在螢幕（電視為 0 度）無關。結果是：畫面相對真實世界永遠是正的；橫拿時是 16:9 填滿電視，直拿時是 9:16 左右留黑邊（FIT_CENTER）。
  SurfaceView（PERFORMANCE）模式不支援自訂方向，所以不用。
- VideoCapture 的方向在開始錄影時寫入影片；錄影中轉動手機不改變影片方向。
- 手機平放（方向未知）時沿用上一個方向。換算邏輯（含 45° 邊界）放在純函式 `LiveCameraLogic.rotationForOrientation`，以 JUnit 測。

### D4 電視偵測：DisplayListener＋Presentation 自動收掉
- 啟動與每次 `onDisplayAdded/Removed/Changed` 時重新挑選螢幕：類別 PRESENTATION、非預設螢幕、狀態不是 OFF 的第一個。
- 有電視且尚未顯示 → 建立 Presentation（黑底、PreviewView、紅點），預覽改到電視，手機的預覽隱藏。
- 電視移除時 Presentation 會被系統自動 dismiss；在 dismiss 監聽中把預覽改回手機，若在錄影則顯示「電視已中斷，錄影繼續」。
- 狀態列文字由 `LiveCameraLogic.describeDisplay(name, w, h)` 產生，例如「電視：Xiaomi TV 1920×1080」，沒有電視時為「電視：未連線」。

### D5 存檔位置與清單
API 29+ 用 `MediaStoreOutputOptions`（RELATIVE_PATH = Movies/AVD，CameraX 自行處理 IS_PENDING）；API 24–28 用 `FileOutputOptions` 寫到 App 專屬 Movies 目錄。
檔名 `AVD鏡頭_yyyyMMdd_HHmmss.mp4`，以 AVD 開頭，既有 `RecordingLibrary` 清單會列出。前端在畫面關閉後重新整理清單（若已打開）。

### D6 聲音與常亮
- 錄影 `withAudioEnabled()`（已授權麥克風時）；App 不播放任何聲音，Miracast 也就沒有麥克風聲音可送到電視。
- Activity 與 Presentation 視窗都加 `FLAG_KEEP_SCREEN_ON`。

### D7 權限
進入畫面時一起請求 CAMERA、RECORD_AUDIO。相機被拒：不綁鏡頭，顯示原因與「重新授權」鈕（若系統不再詢問則改為開啟 App 設定）。
麥克風被拒：照常使用，錄影不含聲音，提示文字註明。

### D8 錄影中停用切換鏡頭
官方文件說 persistent recording 可以在錄影中重新綁定到另一顆鏡頭，但前後鏡頭支援的解析度組合不同時會在綁定時丟例外；
無法實機驗證前，依需求選擇保守做法：錄影中停用「切換鏡頭」。

### D9 CameraX 版本與 media3 對齊
CameraX 1.7.0（需 compileSdk 36、AGP 8.9.1+，本專案 36／8.13.0）。camera-video 依賴 media3-muxer／container 1.9.0，
本專案已用 media3-exoplayer 1.11.1；顯式加入 media3-muxer 與 media3-container 1.11.1，讓 media3 各模組版本一致。

### D10 CI 加跑單元測試
`release.yml` 的 Android 編譯步驟改為 `./gradlew testDebugUnitTest assembleDebug`，原生純函式的 JUnit 在雲端也會執行，失敗即不發布。

## Risks

- 小米 HyperOS 的「投屏」是否以標準無線螢幕（可放 Presentation）呈現，未經實機驗證；若不提供，電視上會維持鏡像手機畫面。
- Miracast 本身有約 100–300 ms 延遲與畫質壓縮，非本 App 可控制。
- 本雲端環境無 Android SDK 與模擬器，原生部分只能靠雲端編譯與實機測試。
