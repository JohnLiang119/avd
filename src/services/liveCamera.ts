/**
 * 即時鏡頭（OpenSpec live-camera-tv）的前端側：只負責開啟原生畫面。
 *
 * 鏡頭、電視（投屏 Presentation 或經熱點的「AVD 鏡頭接收」）、錄影都在原生 `LiveCameraActivity`；畫面關閉後回報本次存了幾個錄影檔。
 */

import { registerPlugin } from '@capacitor/core';

const LiveCameraPlugin = registerPlugin<any>('LiveCamera');

/** 原生畫面關閉時的結果。 */
export interface LiveCameraResult {
  /** 本次存好的錄影檔數 */
  savedCount: number;
}

/** 把原生回傳整理成合法結果；缺漏或非數字視為 0。 */
export function toLiveCameraResult(data: unknown): LiveCameraResult {
  const n = Number((data as any)?.savedCount);
  return { savedCount: Number.isFinite(n) && n > 0 ? Math.floor(n) : 0 };
}

/** 關閉後的提示；沒有存檔時不提示。 */
export function liveCameraClosedMessage(result: LiveCameraResult): string {
  return result.savedCount > 0 ? `已存 ${result.savedCount} 個錄影檔，可在「錄影檔」清單播放或投放` : '';
}

/**
 * 電視位址只取主機名稱或 IPv4（去掉協定、連接埠與路徑）；空白或不合理的值不傳。
 * 經熱點尋找「AVD 鏡頭接收」時先試這台電視（OpenSpec live-camera-hotspot D5）。
 */
export function toTvHost(host: string | null | undefined): string {
  let h = String(host ?? '').trim();
  if (!h) return '';
  h = h.replace(/^[a-z][a-z0-9+.-]*:\/\//i, '').replace(/[/?#].*$/, '');
  if (h.startsWith('[')) return ''; // IPv6：接收端只走 IPv4 區網
  h = h.replace(/:\d+$/, '');
  return /^[a-z0-9.-]+$/i.test(h) ? h : '';
}

/** 開啟即時鏡頭畫面，使用者關閉後才回傳。tvHost：上次投放影片用的電視。 */
export async function openLiveCamera(tvHost?: string | null): Promise<LiveCameraResult> {
  const host = toTvHost(tvHost);
  return toLiveCameraResult(await LiveCameraPlugin.open(host ? { tvHost: host } : {}));
}
