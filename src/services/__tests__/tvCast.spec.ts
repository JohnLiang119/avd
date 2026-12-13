import { describe, it, expect, vi } from 'vitest';

vi.mock('@capacitor/core', () => ({
  registerPlugin: () => ({}),
}));

import {
  isValidIpv4,
  findRememberedTv,
  sanitizeRememberedTv,
  formatCastTime,
  clampSeekTarget,
  volumeToPercent,
  percentToVolume,
  describePlayerState,
  shouldRediscover,
  castErrorOf,
  audioOnlyToggleLabel,
  type TvDevice,
} from '../tvCast';

const tv = (over: Partial<TvDevice> = {}): TvDevice => ({
  name: '客廳電視',
  host: '10.174.50.203',
  udn: 'uuid:aaaa',
  model: 'MiTV-MSSP3',
  ...over,
});

describe('isValidIpv4', () => {
  it('接受一般的區網位址（前後空白忽略）', () => {
    expect(isValidIpv4('10.174.50.203')).toBe(true);
    expect(isValidIpv4(' 192.168.1.5 ')).toBe(true);
  });

  it('拒絕名稱、超出範圍與不完整的位址', () => {
    expect(isValidIpv4('mitv.local')).toBe(false);
    expect(isValidIpv4('256.1.1.1')).toBe(false);
    expect(isValidIpv4('10.0.0')).toBe(false);
    expect(isValidIpv4('010.0.0.1')).toBe(false);
    expect(isValidIpv4('')).toBe(false);
  });
});

describe('findRememberedTv', () => {
  it('沒記住就找不到', () => {
    expect(findRememberedTv([tv()], null)).toBeNull();
  });

  it('IP 變了仍以 UDN 找回（熱點重開後的情況）', () => {
    const moved = tv({ host: '10.174.50.99' });
    const found = findRememberedTv([tv({ udn: 'uuid:other', host: '10.174.50.203' }), moved], {
      udn: 'uuid:aaaa',
      name: '客廳電視',
      host: '10.174.50.203',
    });
    expect(found).toBe(moved);
  });

  it('手動輸入的電視沒有 UDN 時以 IP 比對', () => {
    const d = tv();
    expect(findRememberedTv([d], { udn: '', name: '10.174.50.203', host: '10.174.50.203' })).toBe(d);
  });

  it('UDN 與 IP 都對不上時找不到', () => {
    expect(findRememberedTv([tv()], { udn: 'uuid:zzz', name: 'x', host: '10.0.0.9' })).toBeNull();
  });
});

describe('sanitizeRememberedTv', () => {
  it('還原完整的紀錄', () => {
    expect(sanitizeRememberedTv({ udn: 'uuid:a', name: '電視', host: '10.0.0.2' }))
      .toEqual({ udn: 'uuid:a', name: '電視', host: '10.0.0.2' });
  });

  it('缺名稱時以 IP 代替，缺 UDN 時為空字串', () => {
    expect(sanitizeRememberedTv({ host: '10.0.0.2' })).toEqual({ udn: '', name: '10.0.0.2', host: '10.0.0.2' });
  });

  it('壞資料當作沒記住', () => {
    expect(sanitizeRememberedTv(null)).toBeNull();
    expect(sanitizeRememberedTv('10.0.0.2')).toBeNull();
    expect(sanitizeRememberedTv({ host: 'evil.example.com' })).toBeNull();
  });
});

describe('formatCastTime', () => {
  it('一小時內為 m:ss', () => {
    expect(formatCastTime(0)).toBe('0:00');
    expect(formatCastTime(65.9)).toBe('1:05');
  });

  it('一小時以上為 h:mm:ss', () => {
    expect(formatCastTime(3600 + 2 * 60 + 3)).toBe('1:02:03');
  });

  it('未知長度顯示 --:--', () => {
    expect(formatCastTime(-1)).toBe('--:--');
    expect(formatCastTime(Number.NaN)).toBe('--:--');
  });
});

describe('clampSeekTarget', () => {
  it('範圍內原樣跳轉', () => {
    expect(clampSeekTarget(42, 100)).toBe(42);
  });

  it('倒退超過開頭時跳到 0', () => {
    expect(clampSeekTarget(-7, 100)).toBe(0);
  });

  it('前進超過片尾時停在結束前 1 秒，不讓投放直接結束', () => {
    expect(clampSeekTarget(130, 100)).toBe(99);
  });

  it('片長未知時只擋下負數', () => {
    expect(clampSeekTarget(500, -1)).toBe(500);
    expect(clampSeekTarget(Number.NaN, 100)).toBe(0);
  });
});

describe('音量換算', () => {
  it('0–1 轉成整數百分比', () => {
    expect(volumeToPercent(0.456)).toBe(46);
    expect(volumeToPercent(0)).toBe(0);
    expect(volumeToPercent(1)).toBe(100);
  });

  it('電視尚未回報音量時為 -1', () => {
    expect(volumeToPercent(-1)).toBe(-1);
    expect(volumeToPercent(Number.NaN)).toBe(-1);
  });

  it('百分比轉回 0–1，超出範圍時夾住', () => {
    expect(percentToVolume(35)).toBeCloseTo(0.35);
    expect(percentToVolume(150)).toBe(1);
    expect(percentToVolume(-5)).toBe(0);
  });
});

describe('describePlayerState', () => {
  it('常見狀態轉為中文', () => {
    expect(describePlayerState('PLAYING')).toBe('播放中');
    expect(describePlayerState('PAUSED')).toBe('已暫停');
    expect(describePlayerState('BUFFERING')).toBe('緩衝中');
  });

  it('空狀態顯示連線中，未知狀態原樣顯示', () => {
    expect(describePlayerState('')).toBe('連線中');
    expect(describePlayerState('WEIRD')).toBe('WEIRD');
  });
});

describe('shouldRediscover', () => {
  it('只有連不上才重新搜尋', () => {
    expect(shouldRediscover('UNREACHABLE')).toBe(true);
    for (const code of ['NO_SUBNET', 'CANCELLED', 'CAST_FAILED', undefined]) {
      expect(shouldRediscover(code), String(code)).toBe(false);
    }
  });
});

describe('castErrorOf', () => {
  it('取出 Capacitor 拒絕的代碼與訊息', () => {
    expect(castErrorOf({ code: 'UNREACHABLE', message: '連不上電視' }))
      .toEqual({ code: 'UNREACHABLE', message: '連不上電視' });
  });

  it('沒有代碼或訊息時仍有可顯示的內容', () => {
    expect(castErrorOf('壞掉了')).toEqual({ code: undefined, message: '壞掉了' });
    expect(castErrorOf({})).toEqual({ code: undefined, message: '未知錯誤' });
  });
});

describe('audioOnlyToggleLabel', () => {
  it('只聽聲音時按鈕改為「顯示畫面」，反之為「只聽聲音」', () => {
    expect(audioOnlyToggleLabel(true)).toBe('顯示畫面');
    expect(audioOnlyToggleLabel(false)).toBe('只聽聲音');
  });
});
