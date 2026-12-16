import { describe, it, expect } from 'vitest';

import {
  recordButtonLabel,
  describeSavedRecording,
  sanitizeMaxMinutes,
  sanitizeDelaySeconds,
  buildStartOptions,
  audioFallbackNotice,
  extractWebUrl,
  isPreviewVisible,
  describePreviewStage,
  previewTapPosition,
  normalizeRecordings,
  formatFileSize,
  describeRecordingItem,
  sanitizePreviewImage,
  buildWebRecordOptions,
  isUserCancelled,
  normalizeAudioMode,
  describeBatchDelete,
  parseStartSeconds,
  recordingCastTarget,
  effectiveMute,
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
    expect(buildStartOptions(17, 7)).toEqual({ maxDurationSec: 1020, delaySec: 7, audio: false, audioMode: 'off', mute: false, lockVolume: false });
    expect(buildStartOptions(0, 0)).toEqual({ maxDurationSec: 0, delaySec: 0, audio: false, audioMode: 'off', mute: false, lockVolume: false });
    expect(buildStartOptions(720, 30)).toEqual({ maxDurationSec: 43200, delaySec: 30, audio: false, audioMode: 'off', mute: false, lockVolume: false });
    expect(buildStartOptions('', undefined)).toEqual({ maxDurationSec: 0, delaySec: 0, audio: false, audioMode: 'off', mute: false, lockVolume: false });
    expect(buildStartOptions(99999, 99)).toEqual({ maxDurationSec: 43200, delaySec: 30, audio: false, audioMode: 'off', mute: false, lockVolume: false });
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

describe('錄聲音選項', () => {
  it('buildStartOptions 只有明確的 true 才會要求錄聲音', () => {
    expect(buildStartOptions(0, 0, true).audio).toBe(true);
    expect(buildStartOptions(0, 0, false).audio).toBe(false);
    expect(buildStartOptions(0, 0).audio).toBe(false);
    expect(buildStartOptions(0, 0, 'true').audio).toBe(false);
    expect(buildStartOptions(0, 0, 1).audio).toBe(false);
  });
  it('權限被拒（原生回報 audio=false）時提示這次只錄畫面', () => {
    expect(audioFallbackNotice(true, { audio: false })).toContain('只錄畫面');
  });
  it('有錄到聲音、或沒要求錄聲音時不提示', () => {
    expect(audioFallbackNotice(true, { audio: true })).toBeNull();
    expect(audioFallbackNotice(false, { audio: false })).toBeNull();
    expect(audioFallbackNotice(false, undefined)).toBeNull();
  });
  it('原生端沒回報 audio 欄位（舊版）時不誤報', () => {
    expect(audioFallbackNotice(true, undefined)).toBeNull();
    expect(audioFallbackNotice(true, {})).toBeNull();
  });
});

describe('extractWebUrl', () => {
  it('取出純網址，保留參數與 = 號', () => {
    expect(extractWebUrl('https://m.youku.com/video/id_XNDAzNDc0Nzc3Mg==?source=https%3A%2F%2Ftargurl.clewm.net%2F&firsttime=5'))
      .toBe('https://m.youku.com/video/id_XNDAzNDc0Nzc3Mg==?source=https%3A%2F%2Ftargurl.clewm.net%2F&firsttime=5');
  });
  it('從「標題＋網址」的分享文字中取出網址', () => {
    expect(extractWebUrl('【某影片】請看 https://example.com/v/1.html 很好看')).toBe('https://example.com/v/1.html');
  });
  it('網址後黏著的全形標點與括號不算網址', () => {
    expect(extractWebUrl('看這個：https://example.com/a。')).toBe('https://example.com/a');
    expect(extractWebUrl('（https://example.com/a）')).toBe('https://example.com/a');
  });
  it('只認 http／https；沒有網址、空字串回 null', () => {
    expect(extractWebUrl('javascript:alert(1)')).toBeNull();
    expect(extractWebUrl('file:///sdcard/a.html')).toBeNull();
    expect(extractWebUrl('www.example.com')).toBeNull();
    expect(extractWebUrl('')).toBeNull();
    expect(extractWebUrl(undefined as unknown as string)).toBeNull();
  });
  it('大小寫不敏感的 scheme', () => {
    expect(extractWebUrl('HTTPS://Example.com/x')).toBe('HTTPS://Example.com/x');
  });
});

describe('buildWebRecordOptions', () => {
  it('帶出網址、分鐘轉秒、audio 只有 true 才算', () => {
    expect(buildWebRecordOptions('https://a.com/v', 10, true)).toEqual({ url: 'https://a.com/v', maxDurationSec: 600, audio: true, audioMode: 'mic', mute: false, lockVolume: false, startAtSec: 0 });
    expect(buildWebRecordOptions('https://a.com/v', 0)).toEqual({ url: 'https://a.com/v', maxDurationSec: 0, audio: false, audioMode: 'off', mute: false, lockVolume: false, startAtSec: 0 });
    expect(buildWebRecordOptions('https://a.com/v', '', 'yes')).toEqual({ url: 'https://a.com/v', maxDurationSec: 0, audio: false, audioMode: 'off', mute: false, lockVolume: false, startAtSec: 0 });
  });
});

describe('網頁錄影準備中的按鈕文字', () => {
  it('載入頁面、尚未開始錄時顯示「準備中」', () => {
    expect(recordButtonLabel({ recording: false, preparing: true, startedAt: 0, fileName: '' }, 0, '■')).toBe('準備中');
  });
  it('開始錄之後改顯示計時，不再是準備中', () => {
    expect(recordButtonLabel({ recording: true, preparing: false, startedAt: 1_000_000, fileName: 'a.mp4' }, 1_005_000, '■')).toBe('■ 00:05');
  });
});

describe('網頁錄影預覽', () => {
  const web = (over: Partial<RecordStatus> = {}): RecordStatus => ({
    recording: false, preparing: true, web: true, startedAt: 0, fileName: '', ...over,
  });
  it('只有網頁錄影的準備與錄製中才顯示預覽', () => {
    expect(isPreviewVisible(web())).toBe(true);
    expect(isPreviewVisible(web({ preparing: false, recording: true }))).toBe(true);
    expect(isPreviewVisible(web({ preparing: false, recording: false }))).toBe(false);
    expect(isPreviewVisible(null)).toBe(false);
  });
  it('一般螢幕錄影（非網頁）不顯示預覽', () => {
    expect(isPreviewVisible({ recording: true, web: false, startedAt: 1, fileName: 'a.mp4' })).toBe(false);
    expect(isPreviewVisible({ recording: true, startedAt: 1, fileName: 'a.mp4' })).toBe(false);
  });
  it('階段文字：有就用原生端給的，沒有則依狀態給預設', () => {
    expect(describePreviewStage(web({ stage: '已點擊「點擊試看」，等待影片出現…' }))).toBe('已點擊「點擊試看」，等待影片出現…');
    expect(describePreviewStage(web())).toBe('正在準備…');
    expect(describePreviewStage(web({ preparing: false, recording: true }))).toBe('錄影進行中');
    expect(describePreviewStage(null)).toBe('');
  });
  it('只接受 JPEG data URL 的預覽圖', () => {
    expect(sanitizePreviewImage('data:image/jpeg;base64,/9j/4AAQSkZJRg==')).toBe('data:image/jpeg;base64,/9j/4AAQSkZJRg==');
    expect(sanitizePreviewImage('data:image/svg+xml;base64,PHN2Zz4=')).toBeNull();
    expect(sanitizePreviewImage('https://evil.example/x.jpg')).toBeNull();
    expect(sanitizePreviewImage('data:image/jpeg;base64,abc"onerror="x')).toBeNull();
    expect(sanitizePreviewImage(undefined)).toBeNull();
    expect(sanitizePreviewImage(123)).toBeNull();
  });
});

describe('previewTapPosition', () => {
  const rect = { left: 10, top: 100, width: 400, height: 225 };
  it('換成 0..1 相對座標', () => {
    expect(previewTapPosition(rect, 210, 212.5)).toEqual({ x: 0.5, y: 0.5 });
  });
  it('超出範圍夾回邊界', () => {
    expect(previewTapPosition(rect, -50, 1000)).toEqual({ x: 0, y: 1 });
  });
  it('尺寸或座標無效回傳 null', () => {
    expect(previewTapPosition({ left: 0, top: 0, width: 0, height: 10 }, 1, 1)).toBeNull();
    expect(previewTapPosition(rect, NaN, 1)).toBeNull();
  });
});

describe('已錄影片清單', () => {
  it('normalizeRecordings 丟掉壞項目並新到舊排序', () => {
    const r = normalizeRecordings([
      { id: 'a', name: 'A.mp4', size: 10, addedAt: 1, durationMs: 0 },
      { id: '', name: 'bad' },
      null,
      { id: 'b', name: 'B.mp4', size: 'x', addedAt: 5 },
    ]);
    expect(r.map((i) => i.id)).toEqual(['b', 'a']);
    expect(r[0].size).toBe(0);
    expect(normalizeRecordings(undefined)).toEqual([]);
  });
  it('formatFileSize', () => {
    expect(formatFileSize(0)).toBe('0 KB');
    expect(formatFileSize(500)).toBe('1 KB');
    expect(formatFileSize(5 * 1024 * 1024)).toBe('5.0 MB');
    expect(formatFileSize(2.5 * 1024 ** 3)).toBe('2.5 GB');
  });
  it('describeRecordingItem 含長度、大小、時間', () => {
    const t = new Date(2026, 11, 16, 14, 4).getTime();
    expect(describeRecordingItem({ id: 'a', name: 'n', size: 1024 * 1024, addedAt: t, durationMs: 65000 }))
      .toBe('01:05  ·  1.0 MB  ·  2026/12/16 14:04');
    expect(describeRecordingItem({ id: 'a', name: 'n', size: 2048, addedAt: 0, durationMs: 0 })).toBe('2 KB');
  });
});

describe('聲音來源與錄製時靜音', () => {
  it('normalizeAudioMode：只認 mic／internal，舊版 true＝麥克風，其餘不錄', () => {
    expect(normalizeAudioMode('internal')).toBe('internal');
    expect(normalizeAudioMode('mic')).toBe('mic');
    expect(normalizeAudioMode(true)).toBe('mic');
    expect(normalizeAudioMode('yes')).toBe('off');
    expect(normalizeAudioMode(undefined)).toBe('off');
  });
  it('靜音只在內部音訊且明確為 true 時生效', () => {
    expect(effectiveMute('internal', true)).toBe(true);
    expect(effectiveMute('mic', true)).toBe(false);
    expect(effectiveMute('off', true)).toBe(false);
    expect(effectiveMute('internal', 'true')).toBe(false);
  });
  it('buildStartOptions／buildWebRecordOptions 帶出 audioMode 與 mute', () => {
    expect(buildStartOptions(1, 0, 'internal', true)).toMatchObject({ audio: true, audioMode: 'internal', mute: true });
    expect(buildStartOptions(1, 0, 'mic', true)).toMatchObject({ audioMode: 'mic', mute: false });
    expect(buildWebRecordOptions('https://a.com', 1, 'internal', true)).toMatchObject({ audioMode: 'internal', mute: true });
  });
  it('內部音訊被降級時的提示與麥克風不同', () => {
    expect(audioFallbackNotice('internal', { audio: false })).toContain('內部音訊');
    expect(audioFallbackNotice('mic', { audio: false })).toContain('麥克風');
    expect(audioFallbackNotice('off', { audio: false })).toBeNull();
  });
});

describe('describeBatchDelete', () => {
  it('全部成功、部分失敗、全部失敗', () => {
    expect(describeBatchDelete(3, 0)).toBe('已刪除 3 個影片');
    expect(describeBatchDelete(2, 1)).toContain('另有 1 個無法刪除');
    expect(describeBatchDelete(0, 2)).toContain('2 個影片無法刪除');
  });
});

describe('parseStartSeconds（續錄起始位置）', () => {
  it('秒數與「分:秒」「時:分:秒」', () => {
    expect(parseStartSeconds(330)).toBe(330);
    expect(parseStartSeconds('330')).toBe(330);
    expect(parseStartSeconds('5:30')).toBe(330);
    expect(parseStartSeconds('1:02:03')).toBe(3723);
    expect(parseStartSeconds('0:45')).toBe(45);
  });
  it('空白、負數、無法解析都當 0，過大夾在 12 小時', () => {
    expect(parseStartSeconds('')).toBe(0);
    expect(parseStartSeconds(undefined)).toBe(0);
    expect(parseStartSeconds(-5)).toBe(0);
    expect(parseStartSeconds('abc')).toBe(0);
    expect(parseStartSeconds('5:')).toBe(0);
    expect(parseStartSeconds('1:2:3:4')).toBe(0);
    expect(parseStartSeconds(999999)).toBe(43200);
  });
  it('buildWebRecordOptions 帶出 startAtSec 與 lockVolume', () => {
    expect(buildWebRecordOptions('https://a.com', 0, 'internal', true, true, '5:30'))
      .toMatchObject({ startAtSec: 330, lockVolume: true, mute: true });
    expect(buildWebRecordOptions('https://a.com', 0, 'mic', true, true, 10)).toMatchObject({ lockVolume: false });
  });
});

describe('recordingCastTarget（投影到電視）', () => {
  it('用清單的 URI 當播放地址，標題去掉 .mp4', () => {
    expect(recordingCastTarget({ id: 'content://media/external/video/media/42', name: 'AVD錄影_20261216_160000.mp4' }))
      .toEqual({ mediaUri: 'content://media/external/video/media/42', title: 'AVD錄影_20261216_160000' });
  });
});
