/**
 * 手錶通知的前端側（OpenSpec watch-notify）：訊息文字純函式與插件封裝。
 *
 * 手錶通知＝手機上的一般通知，由「小米運動健康」轉送到小米手錶。開關由 Android 原生端持有
 * （鬧鐘、車機、定時問電視都在 WebView 之外發生），前端不保有副本，每次開設定都經插件讀；
 * 發送時也由原生端判斷開關，前端只管把事件送出去。
 *
 * 所有呼叫都是盡力而為：Windows 沒有這個插件，失敗一律靜默，絕不影響下載流程。
 */

import { registerPlugin } from '@capacitor/core';

const WatchNotifyPlugin = registerPlugin<any>('WatchNotify');

// ---- 型別 ----

export type WatchCategory = 'download' | 'tvMemory' | 'radio' | 'carBluetooth';

export interface WatchNotifySettings {
  enabled: boolean;
  download: boolean;
  tvMemory: boolean;
  radio: boolean;
  carBluetooth: boolean;
  /** 上次投放的電視位址；空字串＝還沒投放過。 */
  tvHost: string;
  /** 上次問電視的一行說明，例如「14:20 電視綠燈，剩 900 MB」。 */
  tvCheck: string;
  notificationsAllowed: boolean;
}

export interface WatchMessage {
  title: string;
  text: string;
}

/** 單一下載結束時需要的欄位（DownloadTask 的子集）。 */
export interface WatchTaskInfo {
  title?: string;
  rawTitle?: string;
  url?: string;
  status: string;
  errorMsg?: string;
}

/** 頻道群組結束時需要的欄位（ChannelGroupTask 的子集）。 */
export interface WatchChannelInfo {
  channelTitle?: string;
  playlists: { subTasks: WatchTaskInfo[] }[];
}

export const DEFAULT_WATCH_SETTINGS: WatchNotifySettings = {
  enabled: true,
  download: true,
  tvMemory: true,
  radio: true,
  carBluetooth: true,
  tvHost: '',
  tvCheck: '',
  notificationsAllowed: true,
};

/** 手動中止的錯誤訊息（與 App.vue processQueue 相同）：不發通知。 */
export const CANCELLED_MESSAGE = '已手動中止下載';
/** 失敗原因最多列幾個字。 */
export const REASON_MAX = 60;
/** 新片通知最多列幾個標題。 */
export const NEW_VIDEO_TITLES_MAX = 3;

// ---- 純函式 ----

/** 超過 max 個字（以 code point 計）以「…」截斷。 */
export function clipText(s: string | null | undefined, max: number): string {
  const t = (s ?? '').trim();
  const chars = Array.from(t);
  return chars.length <= max ? t : chars.slice(0, Math.max(0, max - 1)).join('') + '…';
}

function taskName(task: WatchTaskInfo): string {
  return (task.rawTitle || task.title || task.url || '').trim() || '（未命名）';
}

/** 單一下載結束：成功「下載完成」、最終失敗「下載失敗」；手動中止或還沒結束回 null。 */
export function describeTaskEnd(task: WatchTaskInfo): WatchMessage | null {
  if (task.status === 'success') return { title: '下載完成', text: taskName(task) };
  if (task.status !== 'error' || task.errorMsg === CANCELLED_MESSAGE) return null;
  const reason = clipText(task.errorMsg, REASON_MAX);
  return { title: '下載失敗', text: reason ? `${taskName(task)}\n${reason}` : taskName(task) };
}

/** 頻道群組全部跑完：一則摘要；全部都是手動中止回 null。 */
export function describeChannelEnd(channel: WatchChannelInfo): WatchMessage | null {
  let ok = 0;
  let failed = 0;
  for (const pl of channel.playlists) {
    for (const t of pl.subTasks) {
      if (t.status === 'success') ok++;
      else if (t.status === 'error' && t.errorMsg !== CANCELLED_MESSAGE) failed++;
    }
  }
  if (ok === 0 && failed === 0) return null;
  const name = (channel.channelTitle || '').trim() || '頻道';
  return { title: '頻道下載完成', text: `${name}：成功 ${ok} 部，失敗 ${failed} 部` };
}

/** 定時檢查發現新片：「發現 N 部新片」，內文最多列 3 個標題。 */
export function describeNewVideos(titles: string[]): WatchMessage | null {
  const list = titles.map(t => (t || '').trim()).filter(Boolean);
  if (list.length === 0) return null;
  const shown = list.slice(0, NEW_VIDEO_TITLES_MAX).join('、');
  const rest = list.length > NEW_VIDEO_TITLES_MAX ? ` 等 ${list.length} 部` : '';
  return { title: `發現 ${list.length} 部新片`, text: `${shown}${rest}（已排隊下載）` };
}

/** 原生端回傳的設定 → 型別安全的物件；缺欄位用預設值。 */
export function sanitizeWatchSettings(raw: unknown): WatchNotifySettings {
  const o = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>;
  const bool = (k: keyof WatchNotifySettings) =>
    typeof o[k] === 'boolean' ? (o[k] as boolean) : (DEFAULT_WATCH_SETTINGS[k] as boolean);
  const str = (k: keyof WatchNotifySettings) => (typeof o[k] === 'string' ? (o[k] as string) : '');
  return {
    enabled: bool('enabled'),
    download: bool('download'),
    tvMemory: bool('tvMemory'),
    radio: bool('radio'),
    carBluetooth: bool('carBluetooth'),
    tvHost: str('tvHost'),
    tvCheck: str('tvCheck'),
    notificationsAllowed: bool('notificationsAllowed'),
  };
}

/** 設定頁電視那一行的說明。 */
export function describeTvLine(settings: WatchNotifySettings): string {
  if (!settings.tvHost) return '還沒投放過電視，不知道電視位址（投放一次影片後自動記住）';
  const base = `每 15 分鐘問一次 ${settings.tvHost}`;
  return settings.tvCheck ? `${base}；上次：${settings.tvCheck}` : base;
}

// ---- 插件封裝 ----

export async function getWatchNotifySettings(): Promise<WatchNotifySettings> {
  return sanitizeWatchSettings(await WatchNotifyPlugin.getSettings());
}

export async function setWatchNotifySettings(
  patch: Partial<Pick<WatchNotifySettings, 'enabled' | WatchCategory | 'tvHost'>>,
): Promise<WatchNotifySettings> {
  return sanitizeWatchSettings(await WatchNotifyPlugin.setSettings(patch));
}

/** 發一則手錶通知（原生端依開關決定）。失敗一律靜默。 */
export function postWatchNotify(category: WatchCategory, message: WatchMessage | null): void {
  if (!message) return;
  WatchNotifyPlugin.post({ category, title: message.title, text: message.text }).catch(() => {});
}

/** 測試通知；tv 為這次問電視的結果（沒有電視位址時為 undefined）。 */
export async function testWatchNotify(): Promise<{ posted: boolean; tv?: string; settings: WatchNotifySettings }> {
  const r = await WatchNotifyPlugin.test();
  return {
    posted: r?.posted === true,
    tv: typeof r?.tv === 'string' ? r.tv : undefined,
    settings: sanitizeWatchSettings(r?.settings),
  };
}
