/**
 * Android 手機螢幕錄影的前端側（OpenSpec android-screen-record）：外掛封裝、型別與純函式。
 *
 * 原生端（`ScreenRecordPlugin.java`）負責授權視窗與錄影服務；前端只顯示狀態、自行計時。
 */

import { registerPlugin } from '@capacitor/core';
import { formatElapsed } from './screenRecorder';

export const ScreenRecordPlugin = registerPlugin<any>('ScreenRecord');

/** 原生端推送的錄影狀態（`recordStatus` 事件與 `getStatus` 同一格式）。 */
export interface RecordStatus {
  recording: boolean;
  /** 網頁錄影載入頁面、尋找影片中（尚未開始錄） */
  preparing?: boolean;
  /** 本次是網頁錄影（背景虛擬螢幕），畫面才顯示預覽 */
  web?: boolean;
  /** 目前階段的說明文字，例如「已點擊「點擊試看」」 */
  stage?: string;
  /** 授權後、正式開始前的倒數中 */
  countdown?: boolean;
  /** 倒數結束（正式開始）的時間，epoch 毫秒；非倒數為 0 */
  startsAt?: number;
  /** 本次錄影的時長上限（秒）；0＝不限 */
  maxDurationSec?: number;
  /** 本次錄影包含麥克風聲音 */
  audio?: boolean;
  /** 因達到時長上限而自動停止 */
  autoStopped?: boolean;
  /** 開始錄影的時間（epoch 毫秒）；未錄影為 0 */
  startedAt: number;
  fileName: string;
  /** 結束且成功存檔時為 true */
  saved?: boolean;
  uri?: string;
  /** 給人看的存放位置，例如 Movies/AVD */
  location?: string;
  error?: boolean;
  message?: string;
}

/** 外掛拒絕時的代碼。 */
export type RecordErrorCode = 'CANCELLED' | 'ALREADY_RECORDING' | 'UNSUPPORTED' | string;

/** 時長上限的輸入範圍（分鐘）；0＝不限。上限 12 小時，與原生端的天花板一致。 */
export const RECORD_MAX_MINUTES_LIMIT = 720;

/** 開始倒數的輸入範圍（秒）；0＝授權後立即開始。與原生端的天花板一致。 */
export const RECORD_DELAY_SECONDS_LIMIT = 30;

/**
 * 把使用者輸入轉成 0～limit 的整數。
 *
 * 空白、非數字、負數視為 0（不限／立即）；小數無條件捨去；超過範圍夾在上限，
 * 不讓輸入錯誤變成「永遠錄不完」或被原生端拒絕。
 */
function sanitizeInput(value: unknown, limit: number): number {
  if (value === null || value === undefined || value === '') return 0;
  const n = Number(value);
  if (!Number.isFinite(n) || n <= 0) return 0;
  return Math.min(limit, Math.floor(n));
}

/** 時長上限（分鐘）。大於 0 但不到 1 的輸入（如 0.5）算 1 分鐘，免得被當成「不限」。 */
export function sanitizeMaxMinutes(value: unknown): number {
  const n = Number(value);
  if (Number.isFinite(n) && n > 0 && n < 1) return 1;
  return sanitizeInput(value, RECORD_MAX_MINUTES_LIMIT);
}

export function sanitizeDelaySeconds(value: unknown): number {
  return sanitizeInput(value, RECORD_DELAY_SECONDS_LIMIT);
}

/** 聲音來源：不錄、麥克風、內部音訊（手機播放的聲音，需 Android 10 以上）。 */
export type AudioMode = 'off' | 'mic' | 'internal';

/** 把設定值整理成合法的聲音來源；舊版的布林 true 視為麥克風，其餘一律不錄。 */
export function normalizeAudioMode(value: unknown): AudioMode {
  if (value === 'mic' || value === 'internal') return value;
  return value === true ? 'mic' : 'off';
}

/** 「錄製時靜音」只在內部音訊時有意義（麥克風模式靜音會把聲音也錄沒）。 */
export function effectiveMute(mode: unknown, mute: unknown): boolean {
  return normalizeAudioMode(mode) === 'internal' && mute === true;
}

/** 傳給原生 `start` 的參數：時間控制（秒）、聲音來源與錄製時是否靜音。 */
export function buildStartOptions(
  maxMinutes: unknown,
  delaySec: unknown,
  audio: unknown = 'off',
  mute: unknown = false,
  lock: unknown = false,
): { maxDurationSec: number; delaySec: number; audio: boolean; audioMode: AudioMode; mute: boolean; lockVolume: boolean } {
  const audioMode = normalizeAudioMode(audio);
  return {
    lockVolume: effectiveMute(audioMode, mute) && lock === true,
    maxDurationSec: sanitizeMaxMinutes(maxMinutes) * 60,
    delaySec: sanitizeDelaySeconds(delaySec),
    audio: audioMode !== 'off',
    audioMode,
    mute: effectiveMute(audioMode, mute),
  };
}

/**
 * 從使用者貼上的文字取出第一個 http／https 網址。
 *
 * 從 App 或網頁「分享」出來的常是「標題 + 網址」混在一起，所以不要求整段就是網址；
 * 結尾常黏著的全形標點與括號不算網址的一部分。找不到回傳 null。
 */
export function extractWebUrl(text: string): string | null {
  const m = /https?:\/\/[^\s<>"'「」『』（）()，。、；;]+/i.exec(text ?? '');
  return m ? m[0] : null;
}

/** 網頁影片的起始秒數上限（12 小時）。 */
export const RECORD_START_SECONDS_LIMIT = 12 * 3600;

/**
 * 續錄的起始位置：接受秒數（`90`）或「分:秒」「時:分:秒」（`5:30`、`1:02:03`），
 * 整理成整數秒；空白、負數、無法解析都當 0（從頭開始），並夾在 12 小時內。
 */
export function parseStartSeconds(value: unknown): number {
  if (value === null || value === undefined || value === '') return 0;
  if (typeof value === 'string' && value.includes(':')) {
    const parts = value.trim().split(':');
    if (parts.length > 3 || parts.some((p) => p.trim() === '' || !/^\d+(\.\d+)?$/.test(p.trim()))) return 0;
    const secs = parts.reduce((acc, p) => acc * 60 + Number(p.trim()), 0);
    return Math.min(RECORD_START_SECONDS_LIMIT, Math.floor(secs));
  }
  return sanitizeInput(value, RECORD_START_SECONDS_LIMIT);
}

/** 傳給原生 `recordWeb` 的參數：網址加上時長上限（秒，0＝用原生端的 4 小時安全上限）與是否錄麥克風。 */
export function buildWebRecordOptions(
  url: string,
  maxMinutes: unknown,
  audio: unknown = 'off',
  mute: unknown = false,
  lock: unknown = false,
  startAt: unknown = 0,
): { url: string; maxDurationSec: number; audio: boolean; audioMode: AudioMode; mute: boolean; lockVolume: boolean; startAtSec: number } {
  const audioMode = normalizeAudioMode(audio);
  return {
    startAtSec: parseStartSeconds(startAt),
    lockVolume: effectiveMute(audioMode, mute) && lock === true,
    url,
    maxDurationSec: sanitizeMaxMinutes(maxMinutes) * 60,
    audio: audioMode !== 'off',
    audioMode,
    mute: effectiveMute(audioMode, mute),
  };
}

/**
 * 要求錄聲音、但原生端回報這次不錄（麥克風權限被拒）時的提示；其餘情況不提示。
 * 回傳 null 表示不必顯示任何訊息。
 */
export function audioFallbackNotice(requested: unknown, result: unknown): string | null {
  const mode = normalizeAudioMode(requested);
  if (mode === 'off') return null;
  const granted = (result as { audio?: boolean } | null | undefined)?.audio;
  if (granted !== false) return null;
  return mode === 'internal'
    ? '沒有錄音權限或這支手機不支援內部音訊（需 Android 10 以上），這次只錄畫面'
    : '沒有麥克風權限，這次只錄畫面（可到系統設定開啟）';
}

/** 是否顯示網頁錄影的預覽區：只有網頁錄影、且在準備或錄製中才顯示。 */
export function isPreviewVisible(status: RecordStatus | null): boolean {
  return !!status && !!status.web && (!!status.preparing || !!status.recording);
}

/** 預覽區下方的階段文字；沒有時依狀態給預設說明。 */
export function describePreviewStage(status: RecordStatus | null): string {
  if (!status) return '';
  if (status.stage) return status.stage;
  return status.recording ? '錄影進行中' : status.preparing ? '正在準備…' : '';
}

/** 收到的預覽圖必須是 JPEG data URL 才採用（避免畫面被塞入其他內容）。 */
export function sanitizePreviewImage(value: unknown): string | null {
  return typeof value === 'string' && /^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(value) ? value : null;
}

/**
 * 主畫面按鈕上的字：閒置「錄影」，網頁錄影準備中「準備中」，倒數中「倒數 N」，錄製中「■ mm:ss」
 * （■ 與「停止」同一個字元，見 visualLanguage）。
 */
export function recordButtonLabel(status: RecordStatus | null, nowMs: number, stopGlyph: string): string {
  if (status?.preparing && !status.recording) return '準備中';
  if (status?.countdown && !status.recording) {
    const remaining = Math.max(1, Math.ceil(((status.startsAt ?? 0) - nowMs) / 1000));
    return `倒數 ${remaining}`;
  }
  if (!status || !status.recording) return '錄影';
  const elapsed = status.startedAt > 0 ? (nowMs - status.startedAt) / 1000 : 0;
  return `${stopGlyph} ${formatElapsed(elapsed)}`;
}

/** 存檔成功後 Toast 的文字。 */
export function describeSavedRecording(status: RecordStatus): string {
  const where = status.location || 'Movies/AVD';
  const note = status.autoStopped ? '（已達時長上限，自動停止）' : '';
  return `錄影已儲存到 ${where}：${status.fileName}${note}`;
}

/** 使用者取消授權不算錯誤，不必顯示任何訊息。 */
export function isUserCancelled(error: unknown): boolean {
  return (error as { code?: string } | null)?.code === 'CANCELLED';
}

/**
 * 把使用者在預覽圖上的點擊位置換成 0..1 的相對座標（預覽圖與虛擬螢幕同為 16:9，直接按比例對應）。
 * 圖片尺寸無效時回傳 null；超出範圍的點擊夾回邊界。
 */
export function previewTapPosition(
  rect: { left: number; top: number; width: number; height: number },
  clientX: number,
  clientY: number,
): { x: number; y: number } | null {
  if (!(rect.width > 0) || !(rect.height > 0)) return null;
  if (!Number.isFinite(clientX) || !Number.isFinite(clientY)) return null;
  const clamp = (n: number) => Math.min(1, Math.max(0, n));
  return { x: clamp((clientX - rect.left) / rect.width), y: clamp((clientY - rect.top) / rect.height) };
}

/** 已錄好的影片（原生端 `listRecordings` 回傳的項目）。 */
export interface RecordingItem {
  /** 播放與刪除用的識別（content:// 或 FileProvider URI） */
  id: string;
  name: string;
  size: number;
  /** 建立時間，epoch 毫秒 */
  addedAt: number;
  /** 影片長度（毫秒）；未知為 0 */
  durationMs: number;
}

/** 只留下形狀正確的項目，並依建立時間新到舊排序。 */
export function normalizeRecordings(raw: unknown): RecordingItem[] {
  if (!Array.isArray(raw)) return [];
  const items: RecordingItem[] = [];
  for (const r of raw) {
    if (!r || typeof r !== 'object') continue;
    const o = r as Record<string, unknown>;
    if (typeof o.id !== 'string' || !o.id || typeof o.name !== 'string' || !o.name) continue;
    items.push({
      id: o.id,
      name: o.name,
      size: Number(o.size) > 0 ? Number(o.size) : 0,
      addedAt: Number(o.addedAt) > 0 ? Number(o.addedAt) : 0,
      durationMs: Number(o.durationMs) > 0 ? Number(o.durationMs) : 0,
    });
  }
  return items.sort((a, b) => b.addedAt - a.addedAt);
}

/** 檔案大小：小於 1 MB 顯示 KB，其餘 MB／GB 一位小數。 */
export function formatFileSize(bytes: number): string {
  if (!(bytes > 0)) return '0 KB';
  if (bytes < 1024 * 1024) return `${Math.max(1, Math.round(bytes / 1024))} KB`;
  if (bytes < 1024 * 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
  return `${(bytes / 1024 / 1024 / 1024).toFixed(1)} GB`;
}

/** 清單每列的說明：長度（已知時）、大小、建立時間。 */
export function describeRecordingItem(item: RecordingItem): string {
  const parts: string[] = [];
  if (item.durationMs > 0) parts.push(formatElapsed(item.durationMs / 1000));
  parts.push(formatFileSize(item.size));
  if (item.addedAt > 0) {
    const d = new Date(item.addedAt);
    const p = (n: number) => String(n).padStart(2, '0');
    parts.push(`${d.getFullYear()}/${p(d.getMonth() + 1)}/${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`);
  }
  return parts.join('  ·  ');
}

/** 批次刪除的結果提示：全部成功、部分失敗（附原因）或全部失敗。 */
export function describeBatchDelete(ok: number, failed: number): string {
  if (failed <= 0) return `已刪除 ${ok} 個影片`;
  if (ok <= 0) return `${failed} 個影片無法刪除，請到相簿或檔案管理員刪除`;
  return `已刪除 ${ok} 個，另有 ${failed} 個無法刪除，請到相簿或檔案管理員刪除`;
}

/** 把錄影檔轉成投放到電視需要的「播放地址＋標題」（地址就是清單裡的 content:// URI，投放服務可直接讀取）。 */
export function recordingCastTarget(item: Pick<RecordingItem, 'id' | 'name'>): { mediaUri: string; title: string } {
  return { mediaUri: item.id, title: item.name.replace(/\.mp4$/i, '') };
}
