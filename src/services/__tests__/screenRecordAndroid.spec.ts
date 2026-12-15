import { describe, it, expect } from 'vitest';

import {
  recordButtonLabel,
  describeSavedRecording,
  sanitizeMaxMinutes,
  sanitizeDelaySeconds,
  buildStartOptions,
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
  it('合法輸入原樣保留（數字或數字字串）', () => {
    expect(sanitizeMaxMinutes(17)).toBe(17);
    expect(sanitizeMaxMinutes('45')).toBe(45);
    expect(sanitizeDelaySeconds(7)).toBe(7);
  });
  it('空白、非數字、負數、0 視為 0（不限／立即）', () => {
    for (const v of ['', null, undefined, 'abc', NaN, -5, 0, '0']) {
      expect(sanitizeMaxMinutes(v)).toBe(0);
      expect(sanitizeDelaySeconds(v)).toBe(0);
    }
  });
  it('小數無條件捨去，但時長不到 1 分鐘的正數算 1 分鐘', () => {
    expect(sanitizeMaxMinutes(2.9)).toBe(2);
    expect(sanitizeMaxMinutes(0.5)).toBe(1);
    expect(sanitizeDelaySeconds(2.9)).toBe(2);
  });
  it('超過範圍時夾在上限（時長 12 小時、倒數 30 秒）', () => {
    expect(sanitizeMaxMinutes(720)).toBe(720);
    expect(sanitizeMaxMinutes(99999)).toBe(720);
    expect(sanitizeDelaySeconds(30)).toBe(30);
    expect(sanitizeDelaySeconds(100)).toBe(30);
  });
  it('buildStartOptions：分鐘轉成秒，倒數維持秒', () => {
    expect(buildStartOptions(17, 7)).toEqual({ maxDurationSec: 1020, delaySec: 7 });
    expect(buildStartOptions(0, 0)).toEqual({ maxDurationSec: 0, delaySec: 0 });
    expect(buildStartOptions(720, 30)).toEqual({ maxDurationSec: 43200, delaySec: 30 });
    expect(buildStartOptions('', undefined)).toEqual({ maxDurationSec: 0, delaySec: 0 });
    expect(buildStartOptions(99999, 99)).toEqual({ maxDurationSec: 43200, delaySec: 30 });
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
