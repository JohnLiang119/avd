## 決策

### D1 以 ffmpeg 側載程式錄影，而非瀏覽器的 getDisplayMedia
`getDisplayMedia` 必須每次彈出系統選擇視窗，且在背景用熱鍵觸發時沒有使用者手勢可用，也無法保證輸出是 MP4。
ffmpeg 側載程式已隨 MSI 發布，直接以 `-c:v libx264` 輸出 MP4，行為可預期。

### D2 全域熱鍵用 `tauri-plugin-global-shortcut`
視窗被錄影的目標程式蓋住時，一般的 `keydown` 收不到 F8。全域熱鍵只在 AVD 執行期間註冊，結束時取消註冊。
若 F8 已被其他程式佔用，註冊失敗 MUST 以 Toast 說明，按鈕仍可使用。

### D3 擷取方式：ddagrab 優先，gdigrab 備援
gdigrab 在顯示縮放 125%／150% 時會只擷取左上角一塊（ffmpeg 非 DPI-aware）。ddagrab 走 Desktop Duplication，
以實體像素擷取，不受縮放影響。ddagrab 在遠端桌面或沒有 GPU 時會啟動失敗；啟動後 3 秒內非 0 結束即改用 gdigrab。

### D4 乾淨結束：對 stdin 送 `q`
ffmpeg 收到 `q` 才會寫完 MP4 的 moov 結尾；直接 kill 會得到無法播放的檔案。
停止流程：送 `q` → 最多等 10 秒 → 仍未結束才 kill（此時視為失敗並提示檔案可能損壞）。

### D5 狀態機
`idle → recording → stopping → idle`。`stopping` 期間再按 F8 MUST 忽略，避免重複送出。
錄製中 ffmpeg 自己結束（磁碟滿、顯示卡重置）MUST 回到 `idle` 並以錯誤提示，附 ffmpeg 最後幾行訊息。
