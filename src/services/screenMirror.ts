/**
 * 投螢幕（OpenSpec screen-mirror-hotspot）的前端側：開始／停止，並把原生推來的狀態整理成一行文字。
 *
 * 手機螢幕經熱點即時送到電視上的「AVD 鏡頭接收」；投放本身在原生 `ScreenMirrorService`（前景服務）。
 */

import { registerPlugin, type PluginListenerHandle } from '@capacitor/core';
import { toTvHost } from './liveCamera';

const ScreenMirrorPlugin = registerPlugin<any>('ScreenMirror');

export type MirrorState = 'searching' | 'connected' | 'stopped' | 'error';

export interface MirrorStatus {
  /** 服務正在投放（含尋找電視中） */
  active: boolean;
  state: MirrorState;
  tvName: string;
  /** 實際送出的寬高；還沒連上時為 0 */
  width: number;
  height: number;
  /** 最近一秒實際送出的影格數 */
  fps: number;
  /** 聲音正從電視播出（screen-mirror-audio） */
  audio: boolean;
  /** 電視沒有聲音的原因（例如「未允許錄音」）；有聲或未連上時為空 */
  audioNote: string;
  /** 手機媒體音量被設為 0 中（screen-mirror-av-sync） */
  phoneMuted: boolean;
  message: string;
}

export const IDLE_MIRROR_STATUS: MirrorStatus = {
  active: false, state: 'stopped', tvName: '', width: 0, height: 0, fps: 0, audio: false, audioNote: '', phoneMuted: false, message: '',
};

const STATES: MirrorState[] = ['searching', 'connected', 'stopped', 'error'];

const nonNegativeInt = (v: unknown): number => {
  const n = Number(v);
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0;
};

/** 把原生回傳整理成合法狀態；缺漏或型別不對時取安全的預設值。 */
export function toMirrorStatus(data: unknown): MirrorStatus {
  const d = (data ?? {}) as Record<string, unknown>;
  const state = STATES.includes(d.state as MirrorState) ? (d.state as MirrorState) : 'stopped';
  return {
    active: d.active === true,
    state,
    tvName: typeof d.tvName === 'string' ? d.tvName : '',
    width: nonNegativeInt(d.width),
    height: nonNegativeInt(d.height),
    fps: nonNegativeInt(d.fps),
    audio: d.audio === true,
    audioNote: typeof d.audioNote === 'string' ? d.audioNote : '',
    phoneMuted: d.phoneMuted === true,
    message: typeof d.message === 'string' ? d.message : '',
  };
}

/** 主畫面的一行狀態；沒在投放且沒有訊息時為空字串。 */
export function describeMirrorStatus(s: MirrorStatus): string {
  if (!s.active) return s.message ? `投螢幕：${s.message}` : '';
  if (s.state === 'connected' && s.width > 0 && s.height > 0) {
    const name = s.tvName.trim() || '電視';
    const sound = s.audio
      ? (s.phoneMuted ? '　有聲（手機靜音）' : '　有聲')
      : s.audioNote ? `　電視無聲：${s.audioNote}` : '';
    return `投螢幕：${name}　送出 ${s.width}×${s.height}${s.fps > 0 ? ` @${s.fps}` : ''}${sound}`;
  }
  if (s.state === 'error') return `投螢幕：${s.message || '發生錯誤'}`;
  return `投螢幕：${s.message || '尋找電視上的「AVD 鏡頭接收」…'}（熱點保持開啟）`;
}

/** 「投螢幕時手機靜音」偏好的 localStorage 鍵（screen-mirror-av-sync D5）；預設開。 */
export const MUTE_PHONE_KEY = 'screen_mirror_mute_phone';

/** 讀偏好：只有明確存成 '0' 才是關，其餘（含沒存過）都是開。 */
export function parseMutePhonePref(raw: string | null | undefined): boolean {
  return raw !== '0';
}

export function serializeMutePhonePref(mute: boolean): string {
  return mute ? '1' : '0';
}

/**
 * 開始投螢幕：先跳系統的螢幕擷取授權。tvHost：上次投放影片用的電視，先試它。
 * mutePhone：聲音送到電視時把手機媒體音量設為 0，結束時還原。
 */
export async function startScreenMirror(tvHost?: string | null, mutePhone = true): Promise<void> {
  const host = toTvHost(tvHost);
  await ScreenMirrorPlugin.start(host ? { tvHost: host, mutePhone } : { mutePhone });
}

/** 投放中切換手機靜音。 */
export async function setScreenMirrorMutePhone(mute: boolean): Promise<void> {
  await ScreenMirrorPlugin.setMutePhone({ mute });
}

export async function stopScreenMirror(): Promise<void> {
  await ScreenMirrorPlugin.stop();
}

export async function getScreenMirrorStatus(): Promise<MirrorStatus> {
  return toMirrorStatus(await ScreenMirrorPlugin.getStatus());
}

export function onScreenMirrorStatus(cb: (s: MirrorStatus) => void): Promise<PluginListenerHandle> {
  return ScreenMirrorPlugin.addListener('mirrorStatus', (data: unknown) => cb(toMirrorStatus(data)));
}
