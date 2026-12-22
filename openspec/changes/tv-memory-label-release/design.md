## D1 查完 App 名稱後釋放資源表

- `MemMonitor.label(pkg)` 快取未命中、實際呼叫 `getApplicationLabel` 時計數。
- `queryTop` 把結果送出（浮窗、等待畫面）之後，若這次有新載入，執行 `releaseLabelResources()`：
  - `Runtime.gc()` → `System.runFinalization()`，做兩輪。
  - 第一輪回收 Resources／ResourcesImpl 並執行 AssetManager 的 finalize；第二輪 AssetManager 本身被回收後，
    未被 ResourcesManager 的 LRU（最近 3 個）保留的 ApkAssets 執行 finalize，解除 APK 映射並釋放解析後的原生記憶體。
  - 在 avd-mem-top（背景優先權、一次性）執行，不在主執行緒；串流中與螢幕關閉時本來就不查，不影響串流。
  - Java heap 約 6 MB，GC 為毫秒等級；logcat 記「查 App 名稱載入 N 個資源表，已釋放（x ms）」。
- 只在有新載入時執行：名稱快取最多 64 筆，開啟後第一次查詢載入 12 個，之後只有新出現的 App 才載入。
- 不用 `AssetManager.close()`：ResourcesManager 可能把同一份 ResourcesImpl 給下一次查詢，關掉會讓之後的查詢失敗。

## D2 katniss 名稱

- `MemLogic.panelLabel(label, pkg)` 先查對照表：`com.google.android.katniss` → 「Google 助理」
  （Android TV 的 Google App，提供遙控器語音搜尋與 Google 助理，系統名稱只有「Google」）。
- 只用於等待畫面明細；浮窗沿用 `shortLabel`，AVDMEM01 仍是套件名。

## D3 驗收方式建議

- 量 PSS 時在開啟畫面 15 秒以後（第一次查詢與釋放完成），可見與離開後各量一次 `dumpsys meminfo`。
- 預期 .apk mmap 的差距明顯縮小；最近 3 個 APK 仍由 ResourcesManager 保留，會剩一些。
- .apk mmap 多為唯讀、可回收的檔案頁；若仍超過，可再參考 Private Dirty 的差距。
