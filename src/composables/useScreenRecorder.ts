/**
 * 螢幕錄影的 Tauri 接線（screen-record-f8）：F8 全域熱鍵、ffmpeg 側載程式、計時與提示。
 *
 * 錄影的流程與狀態轉換都在 `services/screenRecorder.ts`（純邏輯、有測試）；
 * 這裡只負責把它接到 Windows 版才有的外掛，Android 與網頁模式整個不啟用。
 */

import { computed, onMounted, onUnmounted, ref } from 'vue';
import { showToast } from 'vant';
import { Command } from '@tauri-apps/plugin-shell';
import { mkdir } from '@tauri-apps/plugin-fs';
import { downloadDir } from '@tauri-apps/api/path';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { register, unregister, isRegistered } from '@tauri-apps/plugin-global-shortcut';

import { isTauri } from '../services/DownloadService';
import {
  createScreenRecorder,
  formatElapsed,
  type RecorderState,
  type RecorderDeps,
} from '../services/screenRecorder';

export const RECORD_HOTKEY = 'F8';
const OUTPUT_SUBDIR = 'AVD/錄影';

/** 實際 ffmpeg 行程：以側載程式啟動，stdin 供送 `q` 優雅結束。 */
const spawnFfmpeg: RecorderDeps['spawn'] = async (args, handlers) => {
  const cmd = Command.sidecar('bin/ffmpeg', args, { encoding: 'utf-8' });
  cmd.stderr.on('data', (line: string) => handlers.onStderr(String(line).trim()));
  cmd.on('error', (message: string) => handlers.onStderr(String(message)));
  cmd.on('close', ({ code }: { code: number | null }) => handlers.onExit(code));
  const child = await cmd.spawn();
  return {
    write: (data: string) => child.write(data),
    kill: () => child.kill(),
  };
};

const prepareOutputDir = async (): Promise<string> => {
  const base = (await downloadDir()).replace(/[/\\]+$/, '');
  const dir = `${base}/${OUTPUT_SUBDIR}`;
  await mkdir(dir, { recursive: true });
  return dir;
};

export interface ScreenRecorderOptions {
  /** 錄影失敗或中斷（已是給使用者看的文字）；呼叫端決定如何顯示與記錄。 */
  onError?: (message: string) => void;
}

export function useScreenRecorder(options: ScreenRecorderOptions = {}) {
  const supported = isTauri();
  const state = ref<RecorderState>('idle');
  const elapsedSeconds = ref(0);
  let startedAt = 0;
  let ticker: ReturnType<typeof setInterval> | null = null;

  const stopTicker = () => {
    if (ticker) clearInterval(ticker);
    ticker = null;
  };

  const recorder = createScreenRecorder(
    { spawn: spawnFfmpeg, prepareOutputDir, now: () => new Date() },
    {
      onStateChange: (next) => {
        state.value = next;
        if (next === 'recording') {
          startedAt = Date.now();
          elapsedSeconds.value = 0;
          stopTicker();
          ticker = setInterval(() => {
            elapsedSeconds.value = (Date.now() - startedAt) / 1000;
          }, 500);
        } else if (next === 'idle') {
          stopTicker();
        }
      },
      onSaved: (_path, fileName) => showToast({ message: `錄影已儲存：${fileName}`, duration: 4000 }),
      onError: (message) => options.onError?.(message),
    },
  );

  const toggle = () => recorder.toggle();

  /** 按鈕文字：閒置「錄影 F8」，錄製中「停止 mm:ss」，收尾中「儲存中…」。 */
  const buttonLabel = computed(() => {
    if (state.value === 'recording') return `停止 ${formatElapsed(elapsedSeconds.value)}`;
    if (state.value === 'stopping') return '儲存中…';
    return `錄影 ${RECORD_HOTKEY}`;
  });

  let hotkeyRegistered = false;
  let unlistenClose: (() => void) | null = null;

  onMounted(async () => {
    if (!supported) return;
    try {
      // 熱重載或重複掛載時，同一個熱鍵不能註冊兩次
      if (await isRegistered(RECORD_HOTKEY)) await unregister(RECORD_HOTKEY);
      await register(RECORD_HOTKEY, (event) => {
        if (event.state === 'Pressed') void toggle();
      });
      hotkeyRegistered = true;
    } catch (e) {
      console.error('註冊 F8 熱鍵失敗', e);
      showToast({ message: 'F8 已被其他程式使用，請改用錄影按鈕', duration: 4000 });
    }

    // 關閉視窗時若還在錄影，先乾淨結束；直接結束程式會讓 MP4 缺少結尾而無法播放。
    try {
      const win = getCurrentWindow();
      unlistenClose = await win.onCloseRequested(async (event) => {
        if (recorder.state === 'idle') return;
        event.preventDefault();
        if (recorder.state === 'recording') await toggle();
        await win.destroy();
      });
    } catch (e) {
      console.error('註冊關閉視窗處理失敗', e);
    }
  });

  onUnmounted(() => {
    stopTicker();
    unlistenClose?.();
    if (hotkeyRegistered) {
      void unregister(RECORD_HOTKEY).catch(() => {});
    }
  });

  return { supported, state, elapsedSeconds, buttonLabel, toggle };
}
