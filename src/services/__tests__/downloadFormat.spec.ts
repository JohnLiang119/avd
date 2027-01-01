import { describe, it, expect } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { VIDEO_FORMAT_SELECTOR } from '../downloadFormat';

describe('下載的格式條件（cast-audio-aac D1）', () => {
  const choices = VIDEO_FORMAT_SELECTOR.split('/');

  it('聲音依序選 AAC 立體聲、任何 AAC、其他 m4a', () => {
    expect(choices).toEqual([
      'bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a][acodec^=mp4a][audio_channels<=2]',
      'bestvideo[ext=mp4]+bestaudio[ext=m4a][acodec^=mp4a][audio_channels<=2]',
      'bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a][acodec^=mp4a]',
      'bestvideo[ext=mp4]+bestaudio[ext=m4a][acodec^=mp4a]',
      'bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a]',
      'bestvideo[ext=mp4]+bestaudio[ext=m4a]',
      'best[ext=mp4]',
      'best',
    ]);
  });

  it('沒有指定編碼的聲音條件只能排在所有 AAC 條件之後', () => {
    const anyCodec = choices.findIndex(c => c.endsWith('+bestaudio[ext=m4a]'));
    const lastAac = choices.map(c => c.includes('[acodec^=mp4a]')).lastIndexOf(true);
    expect(anyCodec).toBeGreaterThan(lastAac);
  });

  it('不含空白（會被當成另一個參數）', () => {
    expect(VIDEO_FORMAT_SELECTOR).not.toMatch(/\s/);
  });

  it('與 Android 端 DownloadFormat.java 的條件相同', () => {
    const java = readFileSync(
      resolve(__dirname, '../../../android/app/src/main/java/com/mattpocock/avd/DownloadFormat.java'), 'utf-8');
    expect(java).toContain(`static final String VIDEO = "${VIDEO_FORMAT_SELECTOR}";`);
  });
});
