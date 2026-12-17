/**
 * 即時鏡頭（OpenSpec live-camera-tv）的前端側：只負責開啟原生畫面。
 *
 * 鏡頭、電視（Presentation）、錄影都在原生 `LiveCameraActivity`；畫面關閉後回報本次存了幾個錄影檔。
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

/** 開啟即時鏡頭畫面，使用者關閉後才回傳。 */
export async function openLiveCamera(): Promise<LiveCameraResult> {
  return toLiveCameraResult(await LiveCameraPlugin.open());
}
