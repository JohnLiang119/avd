# 任務

## 1. 規格
- [x] 1.1 撰寫 proposal、spec。

## 2. 程式
- [x] 2.1 `tvCast.ts`：`castAudioWarning` 改為 `castAudioConvertNote`；更新 vitest。
- [x] 2.2 `App.vue`：`prepareCastUri` 拿掉詢問；對話框拿掉詢問畫面、轉換畫面加說明。

## 3. 驗證與發布
- [x] 3.1 本機：`npm test`、`vue-tsc`、`npm run build`；瀏覽器檢視對話框。
  - `npm test` 654 個通過；`vue-tsc` 無錯誤；`npm run build` 成功。
  - 瀏覽器顯示 `App.vue` 的對話框樣板：轉換畫面（說明、進度、取消）與失敗畫面正常；寫回原檔階段取消鈕停用。
  - 原生端（Java）沒有變更，不需另外觸發只編譯的雲端建置。
- [ ] 3.2 進版、PR、合併、確認 Release。
- [ ] 3.3 實機（使用者）：投放 ec-3 檔時不詢問、直接轉換，完成後電視有聲音。
