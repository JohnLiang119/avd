import { describe, it, expect, vi, beforeEach } from 'vitest';

const plugin = vi.hoisted(() => ({
  probeAudio: vi.fn(),
  convertAudio: vi.fn(),
  cancelConvert: vi.fn(),
  addListener: vi.fn(),
}));

vi.mock('@capacitor/core', () => ({
  registerPlugin: () => plugin,
}));

import {
  toAudioProbe,
  castAudioConvertNote,
  describeConvertProgress,
  convertProgressPercent,
  canCastOriginalAfter,
  probeCastAudio,
  convertCastAudio,
  cancelCastConvert,
  onCastConvertProgress,
} from '../tvCast';

const URI = 'content://media/external/video/media/42';

beforeEach(() => {
  vi.clearAllMocks();
});

describe('toAudioProbe', () => {
  it('保留原生端回報的欄位', () => {
    expect(toAudioProbe({ codec: 'ec-3', codecLabel: 'E-AC-3（杜比數位 Plus）', needsConvert: true, cachedUri: '' }))
      .toEqual({ codec: 'ec-3', codecLabel: 'E-AC-3（杜比數位 Plus）', needsConvert: true, cachedUri: '' });
    expect(toAudioProbe({ codec: 'ac-3', codecLabel: 'AC-3（杜比數位）', needsConvert: true, cachedUri: 'file:///x/a.mp4' }).cachedUri)
      .toBe('file:///x/a.mp4');
  });

  it('沒有名稱時以編碼代替', () => {
    expect(toAudioProbe({ codec: 'Opus', needsConvert: false }).codecLabel).toBe('Opus');
  });

  it('格式不符一律當作不需要轉換', () => {
    const none = { codec: '', codecLabel: '', needsConvert: false, cachedUri: '' };
    expect(toAudioProbe(null)).toEqual(none);
    expect(toAudioProbe(undefined)).toEqual(none);
    expect(toAudioProbe('ec-3')).toEqual(none);
    expect(toAudioProbe({})).toEqual(none);
    // needsConvert 必須是真正的 true，字串或數字不算
    expect(toAudioProbe({ codec: 'ec-3', needsConvert: 'true' }).needsConvert).toBe(false);
    expect(toAudioProbe({ codec: 'ec-3', needsConvert: 1 }).needsConvert).toBe(false);
    expect(toAudioProbe({ codec: 5, cachedUri: 7 })).toEqual(none);
  });
});

describe('castAudioConvertNote', () => {
  it('說明原因、轉換會做的事，以及原檔會被取代', () => {
    const text = castAudioConvertNote('E-AC-3（杜比數位 Plus）');
    expect(text).toContain('聲音格式是 E-AC-3（杜比數位 Plus），電視的投放播放器播不出來。');
    expect(text).toContain('AAC 立體聲');
    expect(text).toContain('畫面不變');
    expect(text).toContain('取代原檔');
    expect(text).toContain('開始投放');
  });

  it('不知道格式名稱時仍是通順的句子', () => {
    expect(castAudioConvertNote('')).toMatch(/^這部影片的聲音格式，電視的投放播放器播不出來。\n正在轉成 AAC 立體聲/);
  });

  it('不是問句：轉換不經詢問就開始', () => {
    expect(castAudioConvertNote('AC-3（杜比數位）')).not.toMatch(/[?？]|要不要|是否/);
  });
});

describe('轉換進度', () => {
  it('各階段的文字', () => {
    expect(describeConvertProgress(null)).toBe('準備轉換…');
    expect(describeConvertProgress({ phase: 'prepare', percent: -1 })).toBe('準備轉換…');
    expect(describeConvertProgress({ phase: 'convert', percent: 0 })).toBe('正在把聲音轉成 AAC… 0%');
    expect(describeConvertProgress({ phase: 'convert', percent: 42 })).toBe('正在把聲音轉成 AAC… 42%');
    expect(describeConvertProgress({ phase: 'convert', percent: -1 })).toBe('正在把聲音轉成 AAC…');
    expect(describeConvertProgress({ phase: 'save', percent: -1 })).toBe('正在存回原檔…');
    expect(describeConvertProgress({ phase: '', percent: 50 })).toBe('準備轉換…');
  });

  it('進度條：準備 0、轉換照百分比、寫回 100', () => {
    expect(convertProgressPercent(null)).toBe(0);
    expect(convertProgressPercent({ phase: 'prepare', percent: -1 })).toBe(0);
    expect(convertProgressPercent({ phase: 'convert', percent: 42 })).toBe(42);
    expect(convertProgressPercent({ phase: 'convert', percent: -1 })).toBe(0);
    expect(convertProgressPercent({ phase: 'convert', percent: 250 })).toBe(100);
    expect(convertProgressPercent({ phase: 'convert', percent: NaN })).toBe(0);
    expect(convertProgressPercent({ phase: 'save', percent: -1 })).toBe(100);
  });
});

describe('canCastOriginalAfter', () => {
  it('原檔沒被動到的失敗仍可直接投放', () => {
    expect(canCastOriginalAfter('CONVERT_FAILED')).toBe(true);
    expect(canCastOriginalAfter('NO_SPACE')).toBe(true);
    expect(canCastOriginalAfter(undefined)).toBe(true);
  });

  it('寫回途中中斷、另一部正在轉、使用者取消：不接著投放', () => {
    expect(canCastOriginalAfter('SAVE_INTERRUPTED')).toBe(false);
    expect(canCastOriginalAfter('BUSY')).toBe(false);
    expect(canCastOriginalAfter('CANCELLED')).toBe(false);
  });
});

describe('probeCastAudio', () => {
  it('回傳原生端的檢查結果', async () => {
    plugin.probeAudio.mockResolvedValue({ codec: 'ec-3', codecLabel: 'E-AC-3（杜比數位 Plus）', needsConvert: true, cachedUri: '' });
    const probe = await probeCastAudio(URI);
    expect(plugin.probeAudio).toHaveBeenCalledWith({ uri: URI });
    expect(probe.needsConvert).toBe(true);
    expect(probe.codec).toBe('ec-3');
  });

  it('檢查失敗不丟例外，當作不需要轉換', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
    plugin.probeAudio.mockRejectedValue(new Error('not implemented'));
    await expect(probeCastAudio(URI)).resolves.toEqual({ codec: '', codecLabel: '', needsConvert: false, cachedUri: '' });
    warn.mockRestore();
  });
});

describe('convertCastAudio', () => {
  it('取代原檔時回傳原位置', async () => {
    plugin.convertAudio.mockResolvedValue({ uri: URI, replaced: true });
    await expect(convertCastAudio(URI)).resolves.toEqual({ uri: URI, replaced: true });
    expect(plugin.convertAudio).toHaveBeenCalledWith({ uri: URI });
  });

  it('無法取代原檔時回傳另外保存的檔案', async () => {
    plugin.convertAudio.mockResolvedValue({ uri: 'file:///data/cast-convert/aac-cache/ab12.mp4', replaced: false });
    await expect(convertCastAudio(URI)).resolves.toEqual({
      uri: 'file:///data/cast-convert/aac-cache/ab12.mp4', replaced: false,
    });
  });

  it('回應缺少位置時退回原位置', async () => {
    plugin.convertAudio.mockResolvedValue({});
    await expect(convertCastAudio(URI)).resolves.toEqual({ uri: URI, replaced: true });
  });

  it('失敗時把原生端的錯誤原樣丟出', async () => {
    const err = Object.assign(new Error('手機空間不足'), { code: 'NO_SPACE' });
    plugin.convertAudio.mockRejectedValue(err);
    await expect(convertCastAudio(URI)).rejects.toBe(err);
  });
});

describe('cancelCastConvert / onCastConvertProgress', () => {
  it('取消會呼叫原生端', async () => {
    plugin.cancelConvert.mockResolvedValue(undefined);
    await cancelCastConvert();
    expect(plugin.cancelConvert).toHaveBeenCalledTimes(1);
  });

  it('進度事件轉成固定的形狀', async () => {
    const handle = { remove: vi.fn() };
    let emit: (data: any) => void = () => {};
    plugin.addListener.mockImplementation((_name: string, cb: (data: any) => void) => {
      emit = cb;
      return Promise.resolve(handle);
    });
    const seen: unknown[] = [];
    await expect(onCastConvertProgress(p => seen.push(p))).resolves.toBe(handle);
    expect(plugin.addListener).toHaveBeenCalledWith('castConvertProgress', expect.any(Function));
    emit({ phase: 'convert', percent: 37 });
    emit({ phase: 'save', percent: -1 });
    emit({ phase: 'convert' });
    emit(null);
    expect(seen).toEqual([
      { phase: 'convert', percent: 37 },
      { phase: 'save', percent: -1 },
      { phase: 'convert', percent: -1 },
      { phase: '', percent: -1 },
    ]);
  });
});
