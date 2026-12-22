## 1. 規格

- [x] 1.1 proposal.md、design.md、delta 規格。

## 2. 實作

- [x] 2.1 `NetSpeed`：速度計算、計數器變小、平滑、格式、/proc/net/dev 解析（JUnit）。
- [x] 2.2 `MemMonitor`：每 1 秒取樣（TrafficStats，備援 /proc/net/dev），來源切換 log，開關條件。
- [x] 2.3 `MemOverlay`：圓點左側顯示速度，固定視窗、圓點位置不變、白字黑描邊、等寬數字欄。

## 3. 驗證與發布

- [x] 3.1 本機：JUnit、以 Android 框架 jar 編譯、`npm test`、`vue-tsc`、`npm run build`。
- [x] 3.2 雲端 workflow_dispatch 編譯成功；進版 1.0.180、PR、合併、確認 Release 含 TVReceiver APK。
  - 2026-12-22：開發分支編譯（run 51088147027）成功，`:tvreceiver:testDebugUnitTest` 有執行；PR #37 合併。
  - 合併後的發布編譯（run 51089106758）第一次失敗：Gradle 下載相依套件時 Maven Central 回 HTTP 429（Too Many Requests），
    與程式無關；重新執行失敗的工作後成功。
  - v1.0.180 Release 含 `TVReceiver_1.0.180.apk`（107,617 bytes）。
- [ ] 3.3 實機（使用者）：
  - 圓點＋速度，閒置接近 0.0。
  - 串流時下載明顯上升，停止後回到 0。
  - 已知速度下載誤差 ±10%。
  - 黃、紅燈時文字正常、不抖動。
  - 待命 PSS 與 CPU。
