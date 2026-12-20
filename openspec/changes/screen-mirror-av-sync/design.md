## D1 幀率上限

- 編碼器設定 `KEY_FRAME_RATE` 與 `max-fps-to-encoder`：寬×高超過 1080p 時為 30，其餘為 60。
  系統的 Surface 輸入端會在編碼前略過多出來的畫面。
- 不在編碼後丟格：H.264 的 P 格參照前一格，丟掉已編碼的格會讓電視後續畫面破碎，直到下一個關鍵影格。
- 關鍵影格間隔維持 1 秒。手機狀態列的「@幀率」即實際送出幀率，用來驗收。

## D2 時間基準

- 影像：VirtualDisplay 送進編碼器的畫面時間戳是 System.nanoTime（CLOCK_MONOTONIC）。編碼器輸出的 PTS（微秒）沿用它。
- 聲音：以 `AudioRecord.getTimestamp(TIMEBASE_MONOTONIC)` 換算每批 PCM 第一個取樣的擷取時間（同一個時鐘，微秒）。
  取不到時退回「開始時間＋已讀取樣數」。
- 協定不變：FRAME 與 AUDIO 本來就帶 PTS 微秒，只是兩者現在可以直接比較。

## D3 電視以聲音為主時鐘

- `AudioPlayer` 每次寫入 AudioTrack 時記一筆（AudioTrack 第幾格、該批的 PTS），保留最近 64 筆。
  - 「現在聽到的 PTS」＝用 `getTimestamp()`（取不到時用 `getPlaybackHeadPosition()`）算出正在播的格，
    再對回所在那筆的 PTS 加上偏移。
  - 300 ms 沒有寫入新聲音（手機暫停或沒聲音）時，聲音時鐘視為無效。
- 影像解碼輸出時：
  - 差值 d＝影格 PTS − 聲音時鐘。
  - d > 40 ms：等到聲音追上再顯示（每 5 ms 重新查時鐘，最多等 1 秒）。
  - d < −100 ms：過期，不顯示（`releaseOutputBuffer(index, false)`）。
  - |d| ≥ 1 秒，或沒有聲音時鐘：收到就顯示（時間基準不一致時不卡住畫面）。
- 影像等待期間解碼輸入會累積，送解碼器的佇列上限由 15 提高到 30（60 fps 時約 0.5 秒）。
- AudioTrack 緩衝維持 4096 格。

## D4 log

- 每秒：
  - 「統計 …」與「音訊 in= drop=」照舊。
  - 有聲音時鐘時，另印一行「同步 影像-聲音=±平均 ms（最小～最大） 影像佇列=n 聲音緩衝=n ms」。
    影像-聲音＝顯示當下的影格 PTS − 聲音時鐘；正值表示畫面超前聲音，負值表示畫面落後。
  - 有過期格時印「丟格 過期 n 格（最多 xx ms）」。
- 佇列滿時印「丟格 佇列滿 n 格，等下一個關鍵影格」。

## D5 手機靜音

- 前端開關存在 localStorage，預設開；開始投螢幕時傳給服務，投放中切換即時生效。
- 何時靜音：聲音開始送到電視時才靜音（尚未連上電視時手機照常出聲）。
  - 記下當時的媒體音量到 SharedPreferences，再設為 0。
- 何時還原：電視斷線、停止、服務結束、App 啟動時（若服務未在執行）。
  - 只在目前音量仍為 0 時還原；使用者自己調過音量就不動，且這次投放不再自動靜音。
- 音量固定的手機（`isVolumeFixed`）不處理。

## D6 版號

- 等待畫面多一行「v<versionName>（版本碼 <versionCode>）」，從 PackageInfo 取。串流播放時等待畫面本來就隱藏。
- `ReceiverService.onCreate` 印 `TVReceiver 版本 <versionName>（版本碼 n）`。
