import { describe, it, expect } from 'vitest';

import {
  recordButtonLabel,
  describeSavedRecording,
  sanitizeMaxMinutes,
  sanitizeDelaySeconds,
  buildStartOptions,
  describeMaxMinutes,
  describeDelaySeconds,
  isUserCancelled,
  type RecordStatus,
} from '../screenRecordAndroid';

const rec = (over: Partial<RecordStatus> = {}): RecordStatus => ({
  recording: true,
  startedAt: 1_000_000,
  fileName: 'AVD錄影_20261215_163045.mp4',
  ...over,
});

describe('recordButtonLabel', () => {
  it('沒有狀態或未錄影時顯示「錄影」', () => {
    expect(recordButtonLabel(null, 0, '■')).toBe('錄影');
    expect(recordButtonLabel(rec({ recording: false }), 5_000_000, '■')).toBe('錄影');
  });
  it('錄製中顯示停止字元與已錄製時間', () => {
    expect(recordButtonLabel(rec(), 1_000_000, '■')).toBe('■ 00:00');
    expect(recordButtonLabel(rec(), 1_065_000, '■')).toBe('■ 01:05');
    expect(recordButtonLabel(rec(), 1_000_000 + 3725_000, '■')).toBe('■ 1:02:05');
  });
  it('時鐘比開始時間早（時間被調整）時不顯示負數', () => {
    expect(recordButtonLabel(rec(), 900_000, '■')).toBe('■ 00:00');
  });
  it('startedAt 未知時顯示 00:00', () => {
    expect(recordButtonLabel(rec({ startedAt: 0 }), 5_000_000, '■')).toBe('■ 00:00');
  });
});

describe('describeSavedRecording', () => {
  it('帶出位置與檔名', () => {
    expect(describeSavedRecording(rec({ saved: true, location: 'Movies/AVD' })))
      .toBe('錄影已儲存到 Movies/AVD：AVD錄影_20261215_163045.mp4');
  });
  it('沒有位置時退回 Movies/AVD', () => {
    expect(describeSavedRecording(rec({ saved: true }))).toContain('Movies/AVD');
  });
});

describe('isUserCancelled', () => {
  it('只有 CANCELLED 代碼算使用者取消', () => {
    expect(isUserCancelled({ code: 'CANCELLED' })).toBe(true);
    expect(isUserCancelled({ code: 'UNSUPPORTED' })).toBe(false);
    expect(isUserCancelled(new Error('x'))).toBe(false);
    expect(isUserCancelled(null)).toBe(false);
  });
});

describe('倒數中的按鈕文字', () => {
  const counting = (startsAt: number): RecordStatus => ({
    recording: false, countdown: true, startsAt, startedAt: 0, fileName: '',
  });
  it('顯示剩餘秒數，無條件進位', () => {
    expect(recordButtonLabel(counting(10_000), 7_000, '■')).toBe('倒數 3');
    expect(recordButtonLabel(counting(10_000), 7_001, '■')).toBe('倒數 3');
    expect(recordButtonLabel(counting(10_000), 9_500, '■')).toBe('倒數 1');
  });
  it('時間已到但原生端尚未回報開始時，最少顯示 1', () => {
    expect(recordButtonLabel(counting(10_000), 10_500, '■')).toBe('倒數 1');
  });
});

describe('時間控制設定', () => {
  it('合法選項原樣保留', () => {
    expect(sanitizeMaxMinutes(30)).toBe(30);
    expect(sanitizeMaxMinutes('10')).toBe(10);
    expect(sanitizeDelaySeconds(5)).toBe(5);
  });
  it('不在選項內、負數、NaN、非整數一律視為 0', () => {
    expect(sanitizeMaxMinutes(7)).toBe(0);
    expect(sanitizeMaxMinutes(-5)).toBe(0);
    expect(sanitizeMaxMinutes(NaN)).toBe(0);
    expect(sanitizeMaxMinutes(1.5)).toBe(0);
    expect(sanitizeMaxMinutes(undefined)).toBe(0);
    expect(sanitizeDelaySeconds(4)).toBe(0);
    expect(sanitizeDelaySeconds('abc')).toBe(0);
  });
  it('buildStartOptions：分鐘轉成秒，倒數維持秒', () => {
    expect(buildStartOptions(5, 3)).toEqual({ maxDurationSec: 300, delaySec: 3 });
    expect(buildStartOptions(0, 0)).toEqual({ maxDurationSec: 0, delaySec: 0 });
    expect(buildStartOptions(120, 10)).toEqual({ maxDurationSec: 7200, delaySec: 10 });
    expect(buildStartOptions(undefined, undefined)).toEqual({ maxDurationSec: 0, delaySec: 0 });
  });
  it('選單文字', () => {
    expect(describeMaxMinutes(0)).toBe('不限');
    expect(describeMaxMinutes(5)).toBe('5 分鐘');
    expect(describeMaxMinutes(60)).toBe('1 小時');
    expect(describeMaxMinutes(120)).toBe('2 小時');
    expect(describeDelaySeconds(0)).toBe('立即開始');
    expect(describeDelaySeconds(3)).toBe('3 秒');
  });
});

describe('自動停止的存檔提示', () => {
  it('達到時長上限時加註', () => {
    expect(describeSavedRecording(rec({ saved: true, autoStopped: true })))
      .toContain('已達時長上限，自動停止');
  });
  it('手動停止不加註', () => {
    expect(describeSavedRecording(rec({ saved: true, autoStopped: false }))).not.toContain('自動停止');
  });
});
