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
  /** 授權後、正式開始前的倒數中 */
  countdown?: boolean;
  /** 倒數結束（正式開始）的時間，epoch 毫秒；非倒數為 0 */
  startsAt?: number;
  /** 本次錄影的時長上限（秒）；0＝不限 */
  maxDurationSec?: number;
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

/** 時長上限的選項（分鐘）；0＝不限。 */
export const RECORD_MAX_MINUTES_OPTIONS = [0, 1, 5, 10, 30, 60, 120] as const;

/** 開始倒數的選項（秒）；0＝按下授權後立即開始。 */
export const RECORD_DELAY_SECONDS_OPTIONS = [0, 3, 5, 10] as const;

/** 設定值若不在選項內（舊資料、被改壞）一律視為 0，不讓壞值影響錄影。 */
function sanitizeOption(value: unknown, options: readonly number[]): number {
  const n = Number(value);
  return Number.isInteger(n) && options.includes(n) ? n : 0;
}

export function sanitizeMaxMinutes(value: unknown): number {
  return sanitizeOption(value, RECORD_MAX_MINUTES_OPTIONS);
}

export function sanitizeDelaySeconds(value: unknown): number {
  return sanitizeOption(value, RECORD_DELAY_SECONDS_OPTIONS);
}

/** 傳給原生 `start` 的時間控制參數（秒）。 */
export function buildStartOptions(maxMinutes: unknown, delaySec: unknown): { maxDurationSec: number; delaySec: number } {
  return {
    maxDurationSec: sanitizeMaxMinutes(maxMinutes) * 60,
    delaySec: sanitizeDelaySeconds(delaySec),
  };
}

/** 設定選單上的文字：0 分鐘為「不限」，整小時顯示「N 小時」。 */
export function describeMaxMinutes(minutes: number): string {
  if (!minutes) return '不限';
  if (minutes >= 60 && minutes % 60 === 0) return `${minutes / 60} 小時`;
  return `${minutes} 分鐘`;
}

export function describeDelaySeconds(seconds: number): string {
  return seconds ? `${seconds} 秒` : '立即開始';
}

/**
 * 主畫面按鈕上的字：閒置「錄影」，倒數中「倒數 N」，錄製中「■ mm:ss」
 * （■ 與「停止」同一個字元，見 visualLanguage）。
 */
export function recordButtonLabel(status: RecordStatus | null, nowMs: number, stopGlyph: string): string {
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
