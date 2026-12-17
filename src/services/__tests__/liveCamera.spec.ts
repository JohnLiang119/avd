import { describe, it, expect } from 'vitest';
import { toLiveCameraResult, liveCameraClosedMessage } from '../liveCamera';

describe('toLiveCameraResult', () => {
  it('取出存檔數，缺漏或不合法視為 0', () => {
    expect(toLiveCameraResult({ savedCount: 2 })).toEqual({ savedCount: 2 });
    expect(toLiveCameraResult({ savedCount: '3' })).toEqual({ savedCount: 3 });
    expect(toLiveCameraResult({})).toEqual({ savedCount: 0 });
    expect(toLiveCameraResult(null)).toEqual({ savedCount: 0 });
    expect(toLiveCameraResult({ savedCount: -1 })).toEqual({ savedCount: 0 });
    expect(toLiveCameraResult({ savedCount: 'x' })).toEqual({ savedCount: 0 });
  });
});

describe('liveCameraClosedMessage', () => {
  it('有存檔才提示', () => {
    expect(liveCameraClosedMessage({ savedCount: 0 })).toBe('');
    expect(liveCameraClosedMessage({ savedCount: 1 })).toBe('已存 1 個錄影檔，可在「錄影檔」清單播放或投放');
  });
});
