/**
 * 投放到電視的前端側：型別、外掛封裝，以及可測試的純函式。
 *
 * 原生端（`TvCastPlugin.java`）負責搜尋、串流與 Cast 連線；前端只記住上次用的電視、
 * 決定何時重新搜尋，並把狀態轉成畫面文字（cast-to-tv design.md D6、D7）。
 */

import { registerPlugin, type PluginListenerHandle } from '@capacitor/core';

const TvCastPlugin = registerPlugin<any>('TvCast');

// ---- 型別 ----

/** 搜尋到的電視。udn 是裝置唯一識別碼，IP 變了也不會變。 */
export interface TvDevice {
  name: string;
  host: string;
  udn: string;
  model: string;
}

/** 記住的電視（下次直接投放，不必再選）。 */
export interface RememberedTv {
  udn: string;
  name: string;
  host: string;
}

/** 投放狀態；原生端在狀態變化時推送，也可主動查詢。 */
export interface CastStatus {
  active: boolean;
  host: string;
  deviceName: string;
  title: string;
  /** Cast 的播放狀態：LOADING、BUFFERING、PLAYING、PAUSED、IDLE */
  playerState: string;
  /** 秒 */
  currentTime: number;
  /** 秒；未知為 -1 */
  duration: number;
  /** 電視播放器音量 0–1；電視尚未回報時為 -1 */
  volume: number;
  muted: boolean;
  /** 只聽聲音：影片以音訊類型投放，電視只播聲音、畫面黑底加標題 */
  audioOnly: boolean;
  /** 投放結束時為 true（播完、電視端關閉、斷線、出錯） */
  ended?: boolean;
  error?: boolean;
  message?: string;
}

/** 原生端拒絕時的代碼（`TvCastManager.CastFailure`）。 */
export type CastErrorCode =
  | 'UNREACHABLE'
  | 'NO_SUBNET'
  | 'CANCELLED'
  | 'CAST_FAILED'
  | 'INVALID_HOST'
  | 'INVALID_URI'
  | string;

// ---- 常數 ----

/** 控制面板「倒退」的秒數。 */
export const CAST_REWIND_SECONDS = 10;

/** 控制面板「前進」的秒數。 */
export const CAST_FORWARD_SECONDS = 30;

/** 搜尋電視的等候時間。熱點下 SSDP 回應通常 1 秒內到，留餘裕給較慢的電視。 */
export const TV_DISCOVER_TIMEOUT_MS = 3000;

// ---- 純函式 ----

const IPV4 = /^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$/;

/** 手動輸入的電視位址是否為 IPv4（原生端只接受 IPv4，這裡先擋下以便即時提示）。 */
export function isValidIpv4(text: string): boolean {
  return IPV4.test(text.trim());
}

/**
 * 在搜尋結果中找回記住的電視。
 *
 * 先比 UDN：熱點或路由器重開後電視的 IP 可能改變，UDN 不會（design.md D6）。
 * 記住的是手動輸入的電視（沒有 UDN）時才退回比 IP。
 */
export function findRememberedTv(devices: TvDevice[], remembered: RememberedTv | null): TvDevice | null {
  if (!remembered) return null;
  if (remembered.udn) {
    const byUdn = devices.find(d => d.udn && d.udn === remembered.udn);
    if (byUdn) return byUdn;
  }
  return devices.find(d => d.host === remembered.host) ?? null;
}

/** 自持久化層還原時的清理：格式不符就當作沒記住，不讓壞資料擋住投放。 */
export function sanitizeRememberedTv(raw: unknown): RememberedTv | null {
  if (!raw || typeof raw !== 'object') return null;
  const { udn, name, host } = raw as Record<string, unknown>;
  if (typeof host !== 'string' || !isValidIpv4(host)) return null;
  return {
    udn: typeof udn === 'string' ? udn : '',
    name: typeof name === 'string' && name ? name : host,
    host,
  };
}

/** 秒數轉成 m:ss 或 h:mm:ss；未知（負數或非數字）顯示 --:--。 */
export function formatCastTime(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds < 0) return '--:--';
  const total = Math.floor(seconds);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const ss = String(s).padStart(2, '0');
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${ss}`;
  return `${m}:${ss}`;
}

/**
 * 倒退／前進／拖曳後要跳到的位置：夾在 0 與片長之間。
 *
 * 片長未知（負數）時只擋下負數。跳到片尾會讓電視立刻播完並結束投放，
 * 故上限留 1 秒，讓使用者還看得到最後一刻、而不是直接被結束。
 */
export function clampSeekTarget(target: number, duration: number): number {
  if (!Number.isFinite(target) || target < 0) return 0;
  if (Number.isFinite(duration) && duration > 0) return Math.min(target, Math.max(0, duration - 1));
  return target;
}

/** 音量（0–1）轉成整數百分比；未知（負數或非數字）為 -1。 */
export function volumeToPercent(level: number): number {
  if (!Number.isFinite(level) || level < 0) return -1;
  return Math.round(Math.min(1, level) * 100);
}

/** 百分比轉成送給電視的音量（0–1），超出範圍時夾住。 */
export function percentToVolume(percent: number): number {
  if (!Number.isFinite(percent)) return 0;
  return Math.max(0, Math.min(100, percent)) / 100;
}

/** 播放狀態的中文說明。 */
export function describePlayerState(state: string): string {
  switch (state) {
    case 'PLAYING': return '播放中';
    case 'PAUSED': return '已暫停';
    case 'BUFFERING': return '緩衝中';
    case 'LOADING': return '載入中';
    case 'IDLE': return '已停止';
    default: return state || '連線中';
  }
}

/**
 * 投放失敗後是否值得重新搜尋電視再試一次。
 *
 * 只有「連不上」才可能是電視換了 IP；格式不支援、不在同一網路、使用者取消，
 * 重新搜尋也不會好，直接回報。
 */
export function shouldRediscover(code: CastErrorCode | undefined): boolean {
  return code === 'UNREACHABLE';
}

/** 控制面板切換鈕的文字：目前只聽聲音時按下會顯示畫面，反之亦然。 */
export function audioOnlyToggleLabel(audioOnly: boolean): string {
  return audioOnly ? '顯示畫面' : '只聽聲音';
}

/** 自 Capacitor 的拒絕中取出錯誤代碼與訊息。 */
export function castErrorOf(e: unknown): { code: CastErrorCode | undefined; message: string } {
  const err = e as any;
  const code = typeof err?.code === 'string' ? err.code : undefined;
  const message = err?.message || (typeof e === 'string' ? e : '') || '未知錯誤';
  return { code, message };
}

function toStatus(data: any): CastStatus {
  const status: CastStatus = {
    active: Boolean(data?.active),
    host: String(data?.host ?? ''),
    deviceName: String(data?.deviceName ?? ''),
    title: String(data?.title ?? ''),
    playerState: String(data?.playerState ?? ''),
    currentTime: Number(data?.currentTime ?? 0),
    duration: Number(data?.duration ?? -1),
    volume: Number(data?.volume ?? -1),
    muted: Boolean(data?.muted),
    audioOnly: Boolean(data?.audioOnly),
  };
  if (data?.ended) status.ended = true;
  if (data?.error) status.error = true;
  if (typeof data?.message === 'string' && data.message) status.message = data.message;
  return status;
}

// ---- 投放前的聲音檢查與轉換（OpenSpec cast-audio-aac） ----

/** 投放前對影片聲音編碼的檢查結果（原生端 `probeAudio`）。 */
export interface CastAudioProbe {
  /** MP4 的編碼四字碼：mp4a、ec-3、ac-3…；沒有聲音軌或讀不懂為空字串 */
  codec: string;
  /** 給使用者看的名稱，例如「E-AC-3（杜比數位 Plus）」 */
  codecLabel: string;
  /** 電視的 Cast 播放器不支援這個編碼，投放後會沒有聲音 */
  needsConvert: boolean;
  /** 先前轉好、但無法取代原檔而留下的檔案；有的話直接投放它。沒有為空字串 */
  cachedUri: string;
}

/** 轉換進度（原生端 `castConvertProgress` 事件）。 */
export interface CastConvertProgress {
  /** prepare 準備、convert 轉換、save 寫回原檔 */
  phase: string;
  /** 0–99；不明為 -1 */
  percent: number;
}

/** 轉換完成後要投放的位置；replaced 為 false 表示原檔沒有被取代，uri 是另外保存的檔案。 */
export interface CastConvertResult {
  uri: string;
  replaced: boolean;
}

/** 原生端的回應轉成檢查結果；缺欄位或格式不符時一律當作不需要轉換（檢查不該擋住投放）。 */
export function toAudioProbe(data: unknown): CastAudioProbe {
  const d = (data && typeof data === 'object' ? data : {}) as Record<string, unknown>;
  const codec = typeof d.codec === 'string' ? d.codec : '';
  return {
    codec,
    codecLabel: typeof d.codecLabel === 'string' && d.codecLabel ? d.codecLabel : codec,
    needsConvert: d.needsConvert === true,
    cachedUri: typeof d.cachedUri === 'string' ? d.cachedUri : '',
  };
}

/**
 * 轉換畫面的說明：為什麼要轉、會做什麼。
 * 轉換不經詢問就開始（cast-audio-auto-convert），所以這裡要講清楚原檔會被取代。
 */
export function castAudioConvertNote(codecLabel: string): string {
  const reason = codecLabel
    ? `聲音格式是 ${codecLabel}，電視的投放播放器播不出來。`
    : '這部影片的聲音格式，電視的投放播放器播不出來。';
  return `${reason}\n正在轉成 AAC 立體聲（畫面不變），轉好後會取代原檔並開始投放。`;
}

/** 轉換進行中顯示的文字。 */
export function describeConvertProgress(progress: CastConvertProgress | null): string {
  switch (progress?.phase) {
    case 'convert':
      return progress.percent >= 0 ? `正在把聲音轉成 AAC… ${progress.percent}%` : '正在把聲音轉成 AAC…';
    case 'save':
      return '正在存回原檔…';
    default:
      return '準備轉換…';
  }
}

/** 進度條的百分比（0–100）：準備階段 0，寫回原檔時 100。 */
export function convertProgressPercent(progress: CastConvertProgress | null): number {
  if (progress?.phase === 'save') return 100;
  if (progress?.phase !== 'convert' || !Number.isFinite(progress.percent)) return 0;
  return Math.max(0, Math.min(100, Math.round(progress.percent)));
}

/**
 * 轉換失敗後原檔還能不能直接投放。
 *
 * 一般的失敗（空間不足、ffmpeg 出錯）發生在動到原檔之前，原檔完好。
 * SAVE_INTERRUPTED 是寫回原檔途中中斷，原檔暫時不完整（下次開啟 App 會補寫）；
 * BUSY 是另一部影片正在轉換，這時投放會和它搶資源。兩者都不該接著投放。
 */
export function canCastOriginalAfter(code: string | undefined): boolean {
  return code !== 'SAVE_INTERRUPTED' && code !== 'BUSY' && code !== 'CANCELLED';
}

// ---- 外掛封裝 ----

export async function discoverTvs(timeoutMs: number = TV_DISCOVER_TIMEOUT_MS): Promise<TvDevice[]> {
  const result = await TvCastPlugin.discover({ timeoutMs });
  const list: any[] = Array.isArray(result?.devices) ? result.devices : [];
  return list.map(d => ({
    name: String(d?.name ?? d?.host ?? ''),
    host: String(d?.host ?? ''),
    udn: String(d?.udn ?? ''),
    model: String(d?.model ?? ''),
  }));
}

/** 開始投放；電視接受媒體後才返回。失敗時丟出帶 `code` 的錯誤（見 {@link castErrorOf}）。 */
export async function castToTv(options: {
  host: string;
  deviceName: string;
  uri: string;
  title: string;
  mimeType?: string;
  /** 只聽聲音（電視不顯示影片畫面） */
  audioOnly?: boolean;
}): Promise<CastStatus> {
  return toStatus(await TvCastPlugin.cast(options));
}

export async function pauseCast(): Promise<void> {
  await TvCastPlugin.pause();
}

export async function resumeCast(): Promise<void> {
  await TvCastPlugin.resume();
}

/** 設定電視音量（0–1）。 */
export async function setCastVolume(level: number): Promise<void> {
  await TvCastPlugin.setVolume({ level });
}

/** 切換靜音（不改變音量大小）。 */
export async function setCastMuted(muted: boolean): Promise<void> {
  await TvCastPlugin.setVolume({ muted });
}

/** 切換只聽聲音／顯示畫面；電視會從目前位置接續播放。 */
export async function setCastAudioOnly(audioOnly: boolean): Promise<CastStatus> {
  return toStatus(await TvCastPlugin.setAudioOnly({ audioOnly }));
}

/** 跳到指定位置（秒）。 */
export async function seekCast(position: number): Promise<void> {
  await TvCastPlugin.seek({ position });
}

export async function stopCast(): Promise<void> {
  await TvCastPlugin.stop();
}

export async function getCastState(): Promise<CastStatus> {
  return toStatus(await TvCastPlugin.getState());
}

/**
 * 投放前檢查影片的聲音編碼。不會丟出例外：檢查失敗（舊版原生端、讀不到檔案）時當作不需要轉換，照常投放。
 */
export async function probeCastAudio(uri: string): Promise<CastAudioProbe> {
  try {
    return toAudioProbe(await TvCastPlugin.probeAudio({ uri }));
  } catch (e) {
    console.warn('無法檢查影片的聲音編碼，照常投放', e);
    return toAudioProbe(null);
  }
}

/** 把影片的聲音轉成 AAC；完成後才返回。失敗時丟出帶 `code` 的錯誤（見 {@link castErrorOf}）。 */
export async function convertCastAudio(uri: string): Promise<CastConvertResult> {
  const result = await TvCastPlugin.convertAudio({ uri });
  return {
    uri: typeof result?.uri === 'string' && result.uri ? result.uri : uri,
    replaced: result?.replaced !== false,
  };
}

/** 取消進行中的轉換；`convertCastAudio` 會以 CANCELLED 失敗。 */
export async function cancelCastConvert(): Promise<void> {
  await TvCastPlugin.cancelConvert();
}

/** 轉換進度。回傳的 handle 供結束時 `remove()`。 */
export function onCastConvertProgress(
  callback: (progress: CastConvertProgress) => void,
): Promise<PluginListenerHandle> {
  return TvCastPlugin.addListener('castConvertProgress', (data: any) => callback({
    phase: String(data?.phase ?? ''),
    percent: Number.isFinite(Number(data?.percent)) ? Number(data.percent) : -1,
  }));
}

/** 投放狀態變化。回傳的 handle 供卸載時 `remove()`。 */
export function onCastStatus(callback: (status: CastStatus) => void): Promise<PluginListenerHandle> {
  return TvCastPlugin.addListener('castStatus', (data: any) => callback(toStatus(data)));
}
