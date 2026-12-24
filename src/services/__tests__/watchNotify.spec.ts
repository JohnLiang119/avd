import { describe, it, expect } from 'vitest';

import {
  CANCELLED_MESSAGE,
  DEFAULT_WATCH_SETTINGS,
  clipText,
  describeChannelEnd,
  describeNewVideos,
  describeTaskEnd,
  describeTvLine,
  sanitizeWatchSettings,
} from '../watchNotify';

describe('clipText', () => {
  it('短字串原樣、長字串以「…」截斷，以字元計', () => {
    expect(clipText('  標題  ', 10)).toBe('標題');
    expect(clipText('一二三四五六', 4)).toBe('一二三…');
    expect(clipText('😀😀😀😀', 3)).toBe('😀😀…');
    expect(clipText(undefined, 5)).toBe('');
  });
});

describe('describeTaskEnd', () => {
  it('成功：下載完成＋標題（優先用原始標題）', () => {
    expect(describeTaskEnd({ status: 'success', title: '[頻道] 標題 (2026/12/24)', rawTitle: '標題' }))
      .toEqual({ title: '下載完成', text: '標題' });
    expect(describeTaskEnd({ status: 'success', url: 'https://youtu.be/x' }))
      .toEqual({ title: '下載完成', text: 'https://youtu.be/x' });
  });

  it('失敗：標題＋原因前 60 字', () => {
    const long = '錯'.repeat(100);
    const m = describeTaskEnd({ status: 'error', rawTitle: '影片', errorMsg: long });
    expect(m?.title).toBe('下載失敗');
    expect(m?.text).toBe(`影片\n${'錯'.repeat(59)}…`);
    expect(describeTaskEnd({ status: 'error', rawTitle: '影片', errorMsg: '' }))
      .toEqual({ title: '下載失敗', text: '影片' });
  });

  it('手動中止與尚未結束不發', () => {
    expect(describeTaskEnd({ status: 'error', rawTitle: '影片', errorMsg: CANCELLED_MESSAGE })).toBeNull();
    expect(describeTaskEnd({ status: 'downloading', rawTitle: '影片' })).toBeNull();
    expect(describeTaskEnd({ status: 'pending', rawTitle: '影片' })).toBeNull();
  });
});

describe('describeChannelEnd', () => {
  it('一則摘要：成功與失敗數，手動中止不算失敗', () => {
    const m = describeChannelEnd({
      channelTitle: '某頻道',
      playlists: [
        { subTasks: [{ status: 'success' }, { status: 'success' }, { status: 'error', errorMsg: '403' }] },
        { subTasks: [{ status: 'success' }, { status: 'error', errorMsg: CANCELLED_MESSAGE }] },
      ],
    });
    expect(m).toEqual({ title: '頻道下載完成', text: '某頻道：成功 3 部，失敗 1 部' });
  });

  it('全部手動中止不發；沒有名稱用「頻道」', () => {
    expect(describeChannelEnd({
      channelTitle: 'x',
      playlists: [{ subTasks: [{ status: 'error', errorMsg: CANCELLED_MESSAGE }] }],
    })).toBeNull();
    expect(describeChannelEnd({ playlists: [{ subTasks: [{ status: 'success' }] }] })?.text)
      .toBe('頻道：成功 1 部，失敗 0 部');
  });
});

describe('describeNewVideos', () => {
  it('最多列 3 個標題，其餘寫「等 N 部」', () => {
    expect(describeNewVideos(['A'])).toEqual({ title: '發現 1 部新片', text: 'A（已排隊下載）' });
    expect(describeNewVideos(['A', 'B', 'C', 'D', ' '])).toEqual({
      title: '發現 4 部新片',
      text: 'A、B、C 等 4 部（已排隊下載）',
    });
    expect(describeNewVideos([])).toBeNull();
    expect(describeNewVideos(['', '  '])).toBeNull();
  });
});

describe('sanitizeWatchSettings', () => {
  it('缺欄位或型別不對時用預設值', () => {
    expect(sanitizeWatchSettings(null)).toEqual(DEFAULT_WATCH_SETTINGS);
    expect(sanitizeWatchSettings({ enabled: false, radio: 'no', tvHost: '192.168.1.5', tvCheck: 3 })).toEqual({
      ...DEFAULT_WATCH_SETTINGS,
      enabled: false,
      tvHost: '192.168.1.5',
    });
  });
});

describe('describeTvLine', () => {
  it('沒有位址、有位址、有上次結果', () => {
    expect(describeTvLine(DEFAULT_WATCH_SETTINGS)).toContain('還沒投放過電視');
    expect(describeTvLine({ ...DEFAULT_WATCH_SETTINGS, tvHost: '192.168.1.5' })).toBe('每 15 分鐘問一次 192.168.1.5');
    expect(describeTvLine({ ...DEFAULT_WATCH_SETTINGS, tvHost: '192.168.1.5', tvCheck: '14:20 電視綠燈，剩 900 MB' }))
      .toBe('每 15 分鐘問一次 192.168.1.5；上次：14:20 電視綠燈，剩 900 MB');
  });
});
