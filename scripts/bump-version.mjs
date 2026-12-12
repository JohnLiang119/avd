#!/usr/bin/env node
/**
 * AVD 進版腳本 —— 一次更新散在 6 個檔案的版號，取代手動進版 commit。
 *
 *   node scripts/bump-version.mjs 1.0.145         進版到 1.0.145（versionCode 自動 +1）
 *   node scripts/bump-version.mjs --check 1.0.145 只檢查 6 處版號是否都等於 1.0.145，不改檔
 *
 * `--check` 供雲端工作流程（.github/workflows/release.yml）在編譯前確認標籤與程式版號一致，
 * 避免發出「標籤 v1.0.145、App 自認 1.0.144」而讓 App 內自動更新無限提示的版本。
 * 純文字取代以保留各檔原本的格式；package.json / package-lock.json 經確認 JSON 重新序列化
 * 與原檔逐位元相同，故以 JSON 處理較穩。
 */
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const SEMVER = /^\d+\.\d+\.\d+$/;

const read = (rel) => readFileSync(join(ROOT, rel), 'utf8');
const write = (rel, text) => writeFileSync(join(ROOT, rel), text, 'utf8');

/** 以正規式取出第一個擷取群組；找不到即中止，免得默默漏改。 */
function match(rel, text, re) {
  const m = text.match(re);
  if (!m) throw new Error(`${rel}：找不到版號欄位（${re}）`);
  return m;
}

/** 每個檔案：get 讀出目前版號，set 寫入新版號（回傳新內容）。 */
const FILES = [
  {
    rel: 'package.json',
    get: (t) => JSON.parse(t).version,
    set: (t, v) => {
      const o = JSON.parse(t);
      o.version = v;
      return JSON.stringify(o, null, 2) + '\n';
    },
  },
  {
    rel: 'package-lock.json',
    get: (t) => {
      const o = JSON.parse(t);
      if (o.version !== o.packages?.['']?.version) {
        throw new Error(`package-lock.json：頂層版號 ${o.version} 與 packages[""] ${o.packages?.['']?.version} 不一致`);
      }
      return o.version;
    },
    set: (t, v) => {
      const o = JSON.parse(t);
      o.version = v;
      o.packages[''].version = v;
      return JSON.stringify(o, null, 2) + '\n';
    },
  },
  {
    // tauri.conf.json 重新序列化會改變格式，故以文字取代第一個（頂層）version。
    rel: 'src-tauri/tauri.conf.json',
    re: /("version":\s*")([^"]+)(")/,
  },
  {
    // [package] 區段的 version 是檔案中第一個行首 version。
    rel: 'src-tauri/Cargo.toml',
    re: /^(version = ")([^"]+)(")/m,
  },
  {
    // 只改本專案套件（name = "app"）那一筆，不動相依套件。
    rel: 'src-tauri/Cargo.lock',
    re: /(\[\[package\]\]\nname = "app"\nversion = ")([^"]+)(")/,
  },
  {
    rel: 'android/app/build.gradle',
    re: /(versionName ")([^"]+)(")/,
  },
];

for (const f of FILES) {
  if (f.re) {
    f.get = (t) => match(f.rel, t, f.re)[2];
    f.set = (t, v) => t.replace(f.re, `$1${v}$3`);
  }
}

function currentVersions() {
  return FILES.map((f) => ({ rel: f.rel, version: f.get(read(f.rel)) }));
}

function check(expected) {
  const rows = currentVersions();
  const bad = rows.filter((r) => r.version !== expected);
  for (const r of rows) {
    console.log(`${r.version === expected ? '✔' : '✘'} ${r.rel}: ${r.version}`);
  }
  if (bad.length) {
    console.error(`\n版號不一致：預期 ${expected}，有 ${bad.length} 個檔案不符。請先執行 node scripts/bump-version.mjs ${expected}`);
    process.exit(1);
  }
  console.log(`\n6 處版號皆為 ${expected}。`);
}

function bump(next) {
  const rows = currentVersions();
  const versions = [...new Set(rows.map((r) => r.version))];
  if (versions.length !== 1) {
    for (const r of rows) console.error(`  ${r.rel}: ${r.version}`);
    throw new Error('進版前各檔版號已不一致，請先手動修正再進版。');
  }
  const prev = versions[0];
  if (prev === next) throw new Error(`目前已是 ${next}，無需進版。`);

  // 先全部算好再寫檔，任何一檔出錯都不會留下改一半的狀態。
  const outputs = FILES.map((f) => ({ rel: f.rel, text: f.set(read(f.rel), next) }));

  const gradle = outputs.find((o) => o.rel === 'android/app/build.gradle');
  const codeMatch = match(gradle.rel, gradle.text, /versionCode (\d+)/);
  const prevCode = Number(codeMatch[1]);
  gradle.text = gradle.text.replace(/versionCode \d+/, `versionCode ${prevCode + 1}`);

  for (const o of outputs) write(o.rel, o.text);
  console.log(`已進版 ${prev} → ${next}（versionCode ${prevCode} → ${prevCode + 1}）：`);
  for (const o of outputs) console.log(`  ${o.rel}`);
}

const args = process.argv.slice(2);
const checkMode = args[0] === '--check';
const version = checkMode ? args[1] : args[0];

if (!version || !SEMVER.test(version)) {
  console.error('用法：node scripts/bump-version.mjs <版號>  或  node scripts/bump-version.mjs --check <版號>');
  console.error('版號格式為 主.次.修，例如 1.0.145');
  process.exit(2);
}

try {
  checkMode ? check(version) : bump(version);
} catch (e) {
  console.error(`錯誤：${e.message}`);
  process.exit(1);
}
