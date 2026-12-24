import { describe, it, expect } from 'vitest';

import {
  RESUME_CHECK_MIN_INTERVAL_MS,
  describeAutoUpdate,
  sanitizeAutoUpdateSettings,
  shouldCheckOnResume,
  shouldPromptVersion,
} from '../appUpdate';

describe('sanitizeAutoUpdateSettings', () => {
  it('缺欄位時預設開啟、不支援免確認', () => {
    expect(sanitizeAutoUpdateSettings(null)).toEqual({ autoUpdate: true, lastCheck: '', silentSupported: false });
    expect(sanitizeAutoUpdateSettings({ autoUpdate: false, lastCheck: '14:20 已是最新 v1.0.196', silentSupported: true }))
      .toEqual({ autoUpdate: false, lastCheck: '14:20 已是最新 v1.0.196', silentSupported: true });
  });
});

describe('describeAutoUpdate', () => {
  it('依是否支援免確認說明，附上次檢查', () => {
    expect(describeAutoUpdate({ autoUpdate: true, lastCheck: '', silentSupported: true })).toContain('直接裝好');
    expect(describeAutoUpdate({ autoUpdate: true, lastCheck: '', silentSupported: false })).toContain('點一下安裝');
    expect(describeAutoUpdate({ autoUpdate: true, lastCheck: '14:20 已是最新 v1.0.196', silentSupported: true }))
      .toMatch(/。上次：14:20 已是最新 v1\.0\.196$/);
  });
});

describe('shouldCheckOnResume', () => {
  const base = { enabled: true, lastCheckAt: 1_000_000, now: 1_000_000 + RESUME_CHECK_MIN_INTERVAL_MS, busy: false };

  it('開關開、超過一分鐘、沒在忙才查', () => {
    expect(shouldCheckOnResume(base)).toBe(true);
    expect(shouldCheckOnResume({ ...base, now: base.lastCheckAt + 30_000 })).toBe(false);
    expect(shouldCheckOnResume({ ...base, enabled: false })).toBe(false);
    expect(shouldCheckOnResume({ ...base, busy: true })).toBe(false);
  });

  it('從沒查過、或時間倒退（改過系統時間）都查', () => {
    expect(shouldCheckOnResume({ ...base, lastCheckAt: 0 })).toBe(true);
    expect(shouldCheckOnResume({ ...base, now: base.lastCheckAt - 5_000 })).toBe(true);
  });
});

describe('shouldPromptVersion', () => {
  it('按過稍後再說的同一版不再跳出，新的一版照常', () => {
    expect(shouldPromptVersion('1.0.196', '')).toBe(true);
    expect(shouldPromptVersion('1.0.196', '1.0.196')).toBe(false);
    expect(shouldPromptVersion('1.0.197', '1.0.196')).toBe(true);
  });
});
