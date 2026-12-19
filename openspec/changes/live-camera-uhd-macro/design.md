## Decisions

### D1 4K 分成「錄影」與「送電視」兩件事
- 錄影：Recorder 的 QualitySelector 改為 UHD（fallback lowerQualityOrHigherThan(UHD)）。切換前以 `Recorder.getVideoCapabilities(cameraInfo).isQualitySupported(UHD, SDR)` 確認。
- 送電視：沿用 live-camera-4k 的條件（經熱點、接收端 maxDecode ≥ 3840x2160、手機編碼器 3840x2160@30），
  另加「這次開啟中尚未證實做不到」。
- 兩路 4K（PRIV RECORD＋PRIV RECORD）不在 Camera2 保證支援的組合內；鏡頭給的預覽小於 4K 或 4K 編碼器開不起來時，
  記下 `streamUhdBlocked`，預覽改回 1080p、錄影維持 4K。
- `reconcileUseCases()` 比對「想要的」與「目前綁定的」預覽／錄影畫質，不同才重建並重新綁定；錄影中不動，錄完（Finalize）再對齊。
  電視連上、斷線、切換畫質、錄影結束都會呼叫。

### D2 微距鏡頭的挑選
- 從 `ProcessCameraProvider.getAvailableCameraInfos()` 取後鏡頭；邏輯鏡頭有多顆實體鏡頭時一併列入（`getPhysicalCameraInfos()`）。
- 規格取自 Camera2：`LENS_INFO_AVAILABLE_FOCAL_LENGTHS`、`LENS_INFO_MINIMUM_FOCUS_DISTANCE`（屈光度）、
  `CONTROL_AF_AVAILABLE_MODES`、`SENSOR_INFO_PIXEL_ARRAY_SIZE`。
- 分數＝焦距 × 最近對焦屈光度（約略正比於近拍放大倍率）；定焦（屈光度 0）不列入；同分時優先支援微距自動對焦的。
- 綁定：以 CameraFilter 指定邏輯鏡頭 ID，實體鏡頭再 `setPhysicalCameraId`。
- 對焦：支援 `CONTROL_AF_MODE_MACRO` 時以 Camera2CameraControl 設定；關閉微距時清除。

## Risks
- 小米可能只開放主鏡頭與前鏡頭；此時微距只能說明限制。實際能看到哪些鏡頭要以手機上的清單為準。
- 實體鏡頭綁定與 4K 錄影的組合依機型而定，失敗時自動退回。
