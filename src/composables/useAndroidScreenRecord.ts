/**
 * Android 手機螢幕錄影的接線（OpenSpec android-screen-record）：按鈕狀態、計時與提示。
 * Windows 版與網頁模式不啟用。
 */

import { computed, onMounted, onUnmounted, ref } from 'vue';
import { showToast } from 'vant';
import { Capacitor, type PluginListenerHandle } from '@capacitor/core';

import { isTauri } from '../services/DownloadService';
import { ACTION_GLYPH } from '../services/visualLanguage';
import {
  ScreenRecordPlugin,
  recordButtonLabel,
  describeSavedRecording,
  isUserCancelled,
  type RecordStatus,
} from '../services/screenRecordAndroid';

export interface AndroidScreenRecordOptions {
  /** 錄影失敗（已是給使用者看的文字）；呼叫端決定如何顯示與記錄。 */
  onError?: (message: string) => void;
}

export function useAndroidScreenRecord(options: AndroidScreenRecordOptions = {}) {
  const supported = !isTauri() && Capacitor.isNativePlatform();
  const status = ref<RecordStatus | null>(null);
  const now = ref(Date.now());
  const busy = ref(false);
  let ticker: ReturnType<typeof setInterval> | null = null;
  let listener: PluginListenerHandle | null = null;

  const recording = computed(() => !!status.value?.recording);
  const buttonLabel = computed(() => recordButtonLabel(status.value, now.value, ACTION_GLYPH.stop));

  const syncTicker = () => {
    if (recording.value && !ticker) {
      now.value = Date.now();
      ticker = setInterval(() => { now.value = Date.now(); }, 500);
    } else if (!recording.value && ticker) {
      clearInterval(ticker);
      ticker = null;
    }
  };

  const apply = (next: RecordStatus) => {
    status.value = next;
    syncTicker();
    if (next.saved) showToast({ message: describeSavedRecording(next), duration: 4000 });
    else if (next.error) options.onError?.(next.message || '錄影失敗');
  };

  const toggle = async () => {
    if (!supported || busy.value) return;
    busy.value = true;
    try {
      if (recording.value) {
        await ScreenRecordPlugin.stop();
      } else {
        await ScreenRecordPlugin.start();
      }
    } catch (e) {
      if (!isUserCancelled(e)) options.onError?.((e as any)?.message || String(e));
    } finally {
      busy.value = false;
    }
  };

  onMounted(async () => {
    if (!supported) return;
    try {
      listener = await ScreenRecordPlugin.addListener('recordStatus', (s: RecordStatus) => apply(s));
      // 畫面重開時錄影可能仍在進行（服務與畫面各自存活）
      apply(await ScreenRecordPlugin.getStatus());
    } catch (e) {
      console.error('初始化螢幕錄影失敗', e);
    }
  });

  onUnmounted(() => {
    if (ticker) clearInterval(ticker);
    ticker = null;
    void listener?.remove();
  });

  return { supported, recording, buttonLabel, busy, toggle };
}
