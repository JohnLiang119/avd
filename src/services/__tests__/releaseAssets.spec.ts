import { describe, it, expect } from 'vitest';

import { pickApkAsset, versionFromTag } from '../releaseAssets';

describe('Release 附件挑選', () => {
  const assets = [
    { name: 'AVD_1.0.107_x64.msi', browser_download_url: 'https://github.com/JohnLiang119/avd/releases/download/v1.0.107/AVD_1.0.107_x64.msi' },
    { name: 'AVD_1.0.107.apk', browser_download_url: 'https://github.com/JohnLiang119/avd/releases/download/v1.0.107/AVD_1.0.107.apk' },
    { name: 'AVD_1.0.107.APK.sha256', browser_download_url: 'https://x/y' },
  ];

  it('挑出 .apk，不會拿到 msi 或校驗檔', () => {
    const picked = pickApkAsset(assets);
    expect(picked?.name).toBe('AVD_1.0.107.apk');
    expect(picked?.url).toContain('/AVD_1.0.107.apk');
  });

  it('副檔名不分大小寫', () => {
    expect(pickApkAsset([{ name: 'AVD.APK', browser_download_url: 'https://x/AVD.APK' }])?.name).toBe('AVD.APK');
  });

  it('沒有 apk、沒有網址、或根本不是陣列時回傳 null', () => {
    expect(pickApkAsset([assets[0]])).toBeNull();
    expect(pickApkAsset([{ name: 'a.apk' }])).toBeNull();
    expect(pickApkAsset(undefined)).toBeNull();
    expect(pickApkAsset({})).toBeNull();
  });

  it('有電視接收端 APK 時仍挑 AVD 本身（不論順序）', () => {
    const withReceiver = [
      { name: 'TVReceiver_1.0.166.apk', browser_download_url: 'https://x/TVReceiver_1.0.166.apk' },
      { name: 'AVD_1.0.166_arm64-v8a.apk', browser_download_url: 'https://x/AVD_1.0.166_arm64-v8a.apk' },
    ];
    expect(pickApkAsset(withReceiver)?.name).toBe('AVD_1.0.166_arm64-v8a.apk');
    expect(pickApkAsset([...withReceiver].reverse())?.name).toBe('AVD_1.0.166_arm64-v8a.apk');
    expect(pickApkAsset([withReceiver[0]])).toBeNull();
  });

  it('有 Prime 鍵對應 APK 時仍挑 AVD 本身；只剩電視用的 APK 時回傳 null', () => {
    const withTvApks = [
      { name: 'PrimeKey_1.0.178.apk', browser_download_url: 'https://x/PrimeKey_1.0.178.apk' },
      { name: 'TVReceiver_1.0.178.apk', browser_download_url: 'https://x/TVReceiver_1.0.178.apk' },
      { name: 'AVD_1.0.178_arm64-v8a.apk', browser_download_url: 'https://x/AVD_1.0.178_arm64-v8a.apk' },
    ];
    expect(pickApkAsset(withTvApks)?.name).toBe('AVD_1.0.178_arm64-v8a.apk');
    expect(pickApkAsset([...withTvApks].reverse())?.name).toBe('AVD_1.0.178_arm64-v8a.apk');
    expect(pickApkAsset([withTvApks[0]])).toBeNull();
    expect(pickApkAsset([withTvApks[0], withTvApks[1]])).toBeNull();
  });

  it('自 tag 取版本號', () => {
    expect(versionFromTag('v1.0.107')).toBe('1.0.107');
    expect(versionFromTag('1.0.107')).toBe('1.0.107');
    expect(versionFromTag(undefined)).toBe('');
  });
});
