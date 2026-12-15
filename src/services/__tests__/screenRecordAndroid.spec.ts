import { describe, it, expect } from 'vitest';

import {
  recordButtonLabel,
  describeSavedRecording,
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
