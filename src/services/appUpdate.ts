/**
 * 背景自動更新的前端側（OpenSpec app-auto-update）：設定的插件封裝與切回 App 時的檢查判斷。
 *
 * 背景檢查、下載、安裝都在 Android 原生端（每 15 分鐘的工作，App 閒置時安裝），開關由原生端持有；
 * 前端只負責設定頁的開關與「切回 App 時檢查」。
 */

import { registerPlugin } from '@capacitor/core';

const AppUpdatePlugin = registerPlugin<any>('AppUpdate');

export interface AutoUpdateSettings {
  autoUpdate: boolean;
  /** 上次背景檢查的一行說明，例如「14:20 已是最新 v1.0.196」。 */
  lastCheck: string;
  /** Android 12 以上可免確認更新自己。 */
  silentSupported: boolean;
}

/** 切回 App 時檢查的最短間隔：一分鐘內切換多次只查一次。 */
export const RESUME_CHECK_MIN_INTERVAL_MS = 60_000;

export function sanitizeAutoUpdateSettings(raw: unknown): AutoUpdateSettings {
  const o = (raw && typeof raw === 'object' ? raw : {}) as Record<string, unknown>;
  return {
    autoUpdate: typeof o.autoUpdate === 'boolean' ? o.autoUpdate : true,
    lastCheck: typeof o.lastCheck === 'string' ? o.lastCheck : '',
    silentSupported: o.silentSupported === true,
  };
}

/** 設定頁「背景自動更新」的說明。 */
export function describeAutoUpdate(s: AutoUpdateSettings): string {
  const how = s.silentSupported
    ? '每 15 分鐘檢查一次，Wi-Fi 下自動下載，App 沒在用時直接裝好（不用按確認）'
    : '每 15 分鐘檢查一次，Wi-Fi 下自動下載，下載好後發通知讓你點一下安裝';
  return s.lastCheck ? `${how}。上次：${s.lastCheck}` : how;
}

export interface ResumeCheckState {
  /** 「開啟 App 時檢查更新」開關。 */
  enabled: boolean;
  lastCheckAt: number;
  now: number;
  /** 更新對話框已開或正在下載。 */
  busy: boolean;
}

/** 切回 App 時要不要檢查更新。 */
export function shouldCheckOnResume(s: ResumeCheckState): boolean {
  if (!s.enabled || s.busy) return false;
  return s.lastCheckAt <= 0 || s.now - s.lastCheckAt >= RESUME_CHECK_MIN_INTERVAL_MS || s.now < s.lastCheckAt;
}

/** 這次開啟期間按過「稍後再說」的版本不再自動跳出；手動檢查不受影響。 */
export function shouldPromptVersion(latest: string, dismissed: string): boolean {
  return !dismissed || latest !== dismissed;
}

export async function getAutoUpdateSettings(): Promise<AutoUpdateSettings> {
  return sanitizeAutoUpdateSettings(await AppUpdatePlugin.getSettings());
}

export async function setAutoUpdate(autoUpdate: boolean): Promise<AutoUpdateSettings> {
  return sanitizeAutoUpdateSettings(await AppUpdatePlugin.setSettings({ autoUpdate }));
}
