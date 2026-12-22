## Why

v1.0.176 實機驗收（MiTV-MSSP3、Android 9、density 2）：畫面可見時 TVReceiver 的 PSS 比離開後多 9.6 MB，
超過「≤ 5 MB」。dumpsys meminfo 分類：
- .apk mmap +8,465 KB（占差距約 88%）、Native Heap +1,716 KB、Dalvik Heap −288 KB、Graphics 0。

原因：
- 綠色時只有等待畫面可見才查前幾名（tv-memory-panel D3），每次查詢對新出現的 App 呼叫
  `PackageManager.getApplicationLabel`。
- 這會為該 App 建立 Resources：映射它的 APK、解析 resources.arsc（.apk mmap 與 Native Heap）。
- 名稱查到就快取，Resources 已無人引用，但前景時 Java 配置很少、ART 幾乎不 GC，
  這些映射一直留到離開畫面、程序轉背景時才被回收。v1.0.176 一次查 12 個 App，比以前更明顯。

另外驗收建議：`com.google.android.katniss` 的系統名稱只有「Google」，使用者看不出是什麼。

## What Changes

- 查前幾名時若有新載入的 App 名稱，在同一條一次性背景執行緒（avd-mem-top）結尾做兩輪 GC 與 finalization，
  讓已不用的資源表立刻解除映射；在 logcat 記一行載入數與耗時。名稱有快取，通常只有開啟後第一次查詢會發生。
- 等待畫面明細把 `com.google.android.katniss` 顯示為「Google 助理」。浮窗與 AVDMEM01 不變。

## Non-goals

- 不改明細版面、百分比、查詢時機；不新增服務、程序、執行緒池、常駐計時器；不寫檔。
- 不改 8765 其他指令、串流行為、右上角浮窗。
- ResourcesManager 會強引用最近 3 個 APK 的資源，這部分無法由 App 釋放。

## Impact

- `android/tvreceiver`：`MemMonitor`（查完名稱後釋放）、`MemLogic.panelLabel`（katniss 名稱），含 JUnit。
