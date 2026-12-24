# OpenSpec 流程規範 (AI Coding Guidelines)

## 核心規則
1. 嚴格遵守此專案的開發流程與 OpenSpec 規範。
2. 所有任務必須先在 proposal.md 進行提案與詳細計畫，禁止產生 implementation_plan.md。
3. 開始執行任務時，需拆解步驟並記錄到 tasks.md。
4. 任務狀態需隨時同步至 tasks.md（完成時務必標記為 [x]）。
5. 語言請全面使用繁體中文。
6. 檔案編碼規範（BOM 並非一律加上，加錯會造成實際故障）：
   - `.ps1`、`.bat`、`.cs`、一般 `.md` 文件：UTF-8 **with** BOM。
   - JSON（`package.json`、`package-lock.json`、`tsconfig*.json` 等）：UTF-8 **無** BOM
     —— BOM 會使 JSON 解析器失敗，Vite 的 JSON loader 會直接中斷建置。
   - `.ts`、`.vue`：UTF-8 **無** BOM，與專案既有原始碼一致（含 `vite.config.ts`）。
   - `.java`：UTF-8 **無** BOM —— javac 不接受 BOM，會直接報
     `illegal character: '﻿'` 與 `class, interface, enum, or record expected`
     而中斷 `compileDebugJavaWithJavac`。以腳本改寫 Java 檔時務必用 `utf-8` 而非 `utf-8-sig`。
   - OpenSpec 的 delta 規格檔（`openspec/changes/*/specs/**/spec.md`）：UTF-8 **無** BOM
     —— BOM 會使 archive 讀不到第一行的 `## Purpose`，靜默在新主規格留下 TBD 佔位符。
   - git commit 訊息檔：UTF-8 **無** BOM —— 否則 BOM 會混進 commit 標題。

## 雲端工作階段的發布規則（使用者 2026-12-13 授權，持續有效）

在 Claude 雲端工作階段修改 AVD 後，**不必詢問**，依序：
1. 驗證：`npm test`、`npx vue-tsc --noEmit`、`npm run build`；修改原生程式（Java／Rust）時，另以開發分支手動觸發
   `release.yml`（`workflow_dispatch`，只編譯）確認 APK 與 MSI 皆編譯成功。
2. App 有變更時進版：`node scripts/bump-version.mjs <版號 patch+1>`，提交訊息 `chore: 版本進版至 v<版號>`。
   只改文件或規格時**不進版**。
3. 推送開發分支，開 PR（標題即 Release 更新說明），以 GitHub API 直接合併到 main。
4. 合併後雲端自動建立標籤 `v<版號>` 與 Release；確認 Release 含 APK 與 MSI 後回報版本與連結。
5. 任一驗證或雲端編譯失敗：**不得合併**，如實回報。

## 本機（Windows）工作階段的發布規則（使用者 2026-12-24 指示）

本機修改 AVD 後同樣走雲端發布，**不再執行 `avd_s/publish_all.ps1`**，不必詢問：
1. 驗證：`npm test`、`npx vue-tsc --noEmit`、`npm run build`；修改原生程式時在本機編譯並測試
   （Android：`gradlew :app:testDebugUnitTest :app:assembleDebug`；Rust：`cargo check`）。
2. App 有變更時以 `node scripts/bump-version.mjs <版號 patch+1>` 進版（只改文件不進版）。
   `src-tauri/Cargo.lock` 若為 CRLF 要先轉 LF，否則腳本找不到版號欄位。
3. `git fetch` 後只做快轉，直接 `git push origin main`。
4. 確認雲端工作流程成功、Release 含 APK 與 MSI 後回報版本與連結。
5. 失敗時不重試、不繞過防呆，如實回報。`publish_all.ps1` 僅在雲端無法使用、且該版號尚未發布時備援。
