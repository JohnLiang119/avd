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

/** 主畫面按鈕上的字：閒置「錄影」，錄製中「■ mm:ss」（■ 與「停止」同一個字元，見 visualLanguage）。 */
export function recordButtonLabel(status: RecordStatus | null, nowMs: number, stopGlyph: string): string {
  if (!status || !status.recording) return '錄影';
  const elapsed = status.startedAt > 0 ? (nowMs - status.startedAt) / 1000 : 0;
  return `${stopGlyph} ${formatElapsed(elapsed)}`;
}

/** 存檔成功後 Toast 的文字。 */
export function describeSavedRecording(status: RecordStatus): string {
  const where = status.location || 'Movies/AVD';
  return `錄影已儲存到 ${where}：${status.fileName}`;
}

/** 使用者取消授權不算錯誤，不必顯示任何訊息。 */
export function isUserCancelled(error: unknown): boolean {
  return (error as { code?: string } | null)?.code === 'CANCELLED';
}
