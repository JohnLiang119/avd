import { describe, it, expect } from 'vitest';
import {
  toMirrorStatus, describeMirrorStatus, IDLE_MIRROR_STATUS, parseMutePhonePref, serializeMutePhonePref,
  parseDimPhonePref,
} from '../screenMirror';

describe('toMirrorStatus', () => {
  it('取出合法欄位', () => {
    expect(toMirrorStatus({
      active: true, state: 'connected', tvName: 'Android TV', width: 848, height: 1920, fps: 30,
      audio: true, audioNote: '', phoneMuted: true, phoneDimmed: true, dimNote: '需允許修改系統設定', message: '',
    })).toEqual({
      active: true, state: 'connected', tvName: 'Android TV', width: 848, height: 1920, fps: 30,
      audio: true, audioNote: '', phoneMuted: true, phoneDimmed: true, dimNote: '需允許修改系統設定', message: '',
    });
  });

  it('缺漏或型別不對時取預設值', () => {
    expect(toMirrorStatus(null)).toEqual(IDLE_MIRROR_STATUS);
    expect(toMirrorStatus({ active: 'yes', state: 'weird', width: -5, fps: 'x', tvName: 3, audio: 1, audioNote: 2, phoneMuted: 'yes', phoneDimmed: 1, dimNote: 5 }))
      .toEqual(IDLE_MIRROR_STATUS);
    expect(toMirrorStatus({ width: '1920.7' }).width).toBe(1920);
  });
});

describe('describeMirrorStatus', () => {
  const base = { ...IDLE_MIRROR_STATUS, active: true };

  it('連上時顯示電視與實際送出的尺寸、幀率', () => {
    expect(describeMirrorStatus({ ...base, state: 'connected', tvName: 'Android TV', width: 1920, height: 848, fps: 30 }))
      .toBe('投螢幕：Android TV　送出 1920×848 @30');
    expect(describeMirrorStatus({ ...base, state: 'connected', tvName: ' ', width: 848, height: 1920, fps: 0 }))
      .toBe('投螢幕：電視　送出 848×1920');
  });

  it('標示電視有沒有聲音', () => {
    const on = { ...base, state: 'connected' as const, tvName: '小米電視', width: 1920, height: 848, fps: 30 };
    expect(describeMirrorStatus({ ...on, audio: true })).toBe('投螢幕：小米電視　送出 1920×848 @30　有聲');
    expect(describeMirrorStatus({ ...on, audio: true, phoneMuted: true }))
      .toBe('投螢幕：小米電視　送出 1920×848 @30　有聲（手機靜音）');
    expect(describeMirrorStatus({ ...on, audio: true, phoneMuted: true, phoneDimmed: true }))
      .toBe('投螢幕：小米電視　送出 1920×848 @30　有聲（手機靜音）　手機調暗');
    expect(describeMirrorStatus({ ...on, audioNote: '未允許錄音' }))
      .toBe('投螢幕：小米電視　送出 1920×848 @30　電視無聲：未允許錄音');
    expect(describeMirrorStatus({ ...on, audioNote: '請更新電視上的 AVD 鏡頭接收' }))
      .toBe('投螢幕：小米電視　送出 1920×848 @30　電視無聲：請更新電視上的 AVD 鏡頭接收');
  });

  it('尋找中提示熱點保持開啟', () => {
    expect(describeMirrorStatus({ ...base, state: 'searching' }))
      .toBe('投螢幕：尋找電視上的「AVD 鏡頭接收」…（熱點保持開啟）');
    expect(describeMirrorStatus({ ...base, state: 'searching', message: '電視已中斷（連線中斷），重新尋找…' }))
      .toBe('投螢幕：電視已中斷（連線中斷），重新尋找…（熱點保持開啟）');
    // 已連上但還沒有尺寸：仍算尋找／準備中
    expect(describeMirrorStatus({ ...base, state: 'connected' }))
      .toBe('投螢幕：尋找電視上的「AVD 鏡頭接收」…（熱點保持開啟）');
  });

  it('錯誤與停止', () => {
    expect(describeMirrorStatus({ ...base, state: 'error', message: '無法建立 848×1920 的編碼器' }))
      .toBe('投螢幕：無法建立 848×1920 的編碼器');
    expect(describeMirrorStatus(IDLE_MIRROR_STATUS)).toBe('');
    expect(describeMirrorStatus({ ...IDLE_MIRROR_STATUS, message: '螢幕分享已停止' })).toBe('投螢幕：螢幕分享已停止');
  });
});

describe('手機靜音偏好', () => {
  it('預設開，只有存成 0 才是關', () => {
    expect(parseMutePhonePref(null)).toBe(true);
    expect(parseMutePhonePref(undefined)).toBe(true);
    expect(parseMutePhonePref('1')).toBe(true);
    expect(parseMutePhonePref('0')).toBe(false);
    expect(parseMutePhonePref(serializeMutePhonePref(false))).toBe(false);
    expect(parseMutePhonePref(serializeMutePhonePref(true))).toBe(true);
  });
});

describe('手機調暗偏好', () => {
  it('預設關，只有存成 1 才是開', () => {
    expect(parseDimPhonePref(null)).toBe(false);
    expect(parseDimPhonePref('0')).toBe(false);
    expect(parseDimPhonePref('1')).toBe(true);
    expect(parseDimPhonePref(serializeMutePhonePref(true))).toBe(true);
  });
});
