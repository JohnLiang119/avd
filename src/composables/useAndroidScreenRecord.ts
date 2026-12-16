/**
 * Android 手機螢幕錄影的接線（OpenSpec android-screen-record）：按鈕狀態、計時與提示。
 * Windows 版與網頁模式不啟用。
 */

import { computed, onMounted, onUnmounted, ref } from 'vue';
import { showToast, showConfirmDialog } from 'vant';
import { Capacitor, type PluginListenerHandle } from '@capacitor/core';

import { isTauri } from '../services/DownloadService';
import { ACTION_GLYPH } from '../services/visualLanguage';
import {
  ScreenRecordPlugin,
  recordButtonLabel,
  buildStartOptions,
  audioFallbackNotice,
  extractWebUrl,
  isPreviewVisible,
  describePreviewStage,
  sanitizePreviewImage,
  previewTapPosition,
  normalizeRecordings,
  describeBatchDelete,
  type RecordingItem,
  buildWebRecordOptions,
  describeSavedRecording,
  isUserCancelled,
  type RecordStatus,
} from '../services/screenRecordAndroid';

export interface AndroidScreenRecordOptions {
  /** 錄影成功存檔後通知（例如把「續錄起始秒數」歸零，免得下次忘了而從中間開始）。 */
  onSaved?: () => void;
  /** 錄影失敗（已是給使用者看的文字）；呼叫端決定如何顯示與記錄。 */
  onError?: (message: string) => void;
  /** 目前的時間控制設定：時長上限（分鐘，0＝不限）與開始倒數（秒，0＝立即）。每次開始時才讀取。 */
  getTimeSettings?: () => { maxMinutes: unknown; delaySec: unknown; audio?: unknown; mute?: unknown; lockVolume?: unknown; startAt?: unknown };
}

export function useAndroidScreenRecord(options: AndroidScreenRecordOptions = {}) {
  const supported = !isTauri() && Capacitor.isNativePlatform();
  const status = ref<RecordStatus | null>(null);
  const now = ref(Date.now());
  const busy = ref(false);
  let ticker: ReturnType<typeof setInterval> | null = null;
  let listener: PluginListenerHandle | null = null;
  let previewListener: PluginListenerHandle | null = null;
  /** 網頁錄影的預覽縮圖（JPEG data URL）；沒在預覽時為空字串。 */
  const previewImage = ref('');

  const recording = computed(() => !!status.value?.recording);
  /** 準備、倒數或錄製中：按鈕此時的作用是「停止／取消」。 */
  const active = computed(() => recording.value || !!status.value?.countdown || !!status.value?.preparing);
  const previewVisible = computed(() => isPreviewVisible(status.value));
  const previewStage = computed(() => describePreviewStage(status.value));
  const buttonLabel = computed(() => recordButtonLabel(status.value, now.value, ACTION_GLYPH.stop));

  const syncTicker = () => {
    if (active.value && !ticker) {
      now.value = Date.now();
      ticker = setInterval(() => { now.value = Date.now(); }, 500);
    } else if (!active.value && ticker) {
      clearInterval(ticker);
      ticker = null;
    }
  };

  const apply = (next: RecordStatus) => {
    status.value = next;
    if (!isPreviewVisible(next)) previewImage.value = '';
    syncTicker();
    if (next.saved) {
      showToast({ message: describeSavedRecording(next), duration: 4000 });
      void loadRecordings(); // 清單開著時，新錄好的立刻出現
      options.onSaved?.();
    }
    else if (next.error) options.onError?.(next.message || '錄影失敗');
  };

  const toggle = async () => {
    if (!supported || busy.value) return;
    busy.value = true;
    try {
      if (active.value) {
        await ScreenRecordPlugin.stop();
      } else {
        const t = options.getTimeSettings?.();
        const startOptions = buildStartOptions(t?.maxMinutes, t?.delaySec, t?.audio, t?.mute, t?.lockVolume);
        const result = await ScreenRecordPlugin.start(startOptions);
        const notice = audioFallbackNotice(startOptions.audioMode, result);
        if (notice) showToast({ message: notice, duration: 4000 });
      }
    } catch (e) {
      if (!isUserCancelled(e)) options.onError?.((e as any)?.message || String(e));
    } finally {
      busy.value = false;
    }
  };

  /** 錄網頁影片：開啟網頁、自動錄影並播放，播完自動停止存檔。text 可混有標題文字。 */
  const recordWeb = async (text: string) => {
    if (!supported || busy.value) return;
    if (active.value) {
      showToast('正在錄影中，請先停止');
      return;
    }
    const url = extractWebUrl(text);
    if (!url) {
      showToast('請先在網址欄貼上影片網址（http:// 或 https:// 開頭）');
      return;
    }
    busy.value = true;
    try {
      const t = options.getTimeSettings?.();
      const webOptions = buildWebRecordOptions(url, t?.maxMinutes, t?.audio, t?.mute, t?.lockVolume, t?.startAt);
      const result = await ScreenRecordPlugin.recordWeb(webOptions);
      const notice = audioFallbackNotice(webOptions.audioMode, result);
      if (notice) showToast({ message: notice, duration: 4000 });
    } catch (e) {
      if (!isUserCancelled(e)) options.onError?.((e as any)?.message || String(e));
    } finally {
      busy.value = false;
    }
  };

  /** 使用者在預覽圖上點一下，幫背景網頁點（例如「點擊試看」沒被自動點到時）。 */
  const tapPreview = (e: MouseEvent) => {
    const el = e.currentTarget as HTMLElement | null;
    if (!el || !previewVisible.value) return;
    const pos = previewTapPosition(el.getBoundingClientRect(), e.clientX, e.clientY);
    if (!pos) return;
    void ScreenRecordPlugin.tapPreview(pos).catch(() => {});
  };

  // ---- 已錄影片清單（design.md D13）----
  const recordings = ref<RecordingItem[]>([]);
  const recordingsLoading = ref(false);

  const loadRecordings = async () => {
    if (!supported) return;
    recordingsLoading.value = true;
    try {
      const r = await ScreenRecordPlugin.listRecordings();
      recordings.value = normalizeRecordings(r?.items);
    } catch (e) {
      options.onError?.((e as any)?.message || String(e));
    } finally {
      recordingsLoading.value = false;
    }
  };

  const playRecording = async (item: RecordingItem) => {
    try {
      await ScreenRecordPlugin.playRecording({ id: item.id });
    } catch (e) {
      showToast((e as any)?.message || '無法播放');
    }
  };

  const deleteRecording = async (item: RecordingItem) => {
    try {
      await showConfirmDialog({
        title: '刪除錄影',
        message: `要刪除「${item.name}」嗎？檔案會從手機移除，無法復原。`,
        confirmButtonText: '刪除',
        cancelButtonText: '取消',
      });
    } catch {
      return; // 取消
    }
    try {
      await ScreenRecordPlugin.deleteRecording({ id: item.id });
      showToast('已刪除');
    } catch (e) {
      showToast({ message: (e as any)?.message || '無法刪除', duration: 4000 });
    }
    await loadRecordings();
  };

  // 批次刪除：進入選取模式後勾選多部影片，一次刪除
  const selecting = ref(false);
  const selectedIds = ref<string[]>([]);

  const toggleSelecting = () => {
    selecting.value = !selecting.value;
    selectedIds.value = [];
  };
  const toggleSelected = (id: string) => {
    selectedIds.value = selectedIds.value.includes(id)
      ? selectedIds.value.filter((x) => x !== id)
      : [...selectedIds.value, id];
  };
  const allSelected = computed(
    () => recordings.value.length > 0 && selectedIds.value.length === recordings.value.length,
  );
  const toggleSelectAll = () => {
    selectedIds.value = allSelected.value ? [] : recordings.value.map((r) => r.id);
  };

  const deleteSelected = async () => {
    const ids = selectedIds.value.filter((id) => recordings.value.some((r) => r.id === id));
    if (!ids.length) return;
    try {
      await showConfirmDialog({
        title: '刪除所選錄影',
        message: `要刪除選取的 ${ids.length} 個影片嗎？檔案會從手機移除，無法復原。`,
        confirmButtonText: '刪除',
        cancelButtonText: '取消',
      });
    } catch {
      return; // 取消
    }
    let ok = 0;
    let failed = 0;
    for (const id of ids) {
      try {
        await ScreenRecordPlugin.deleteRecording({ id });
        ok++;
      } catch {
        failed++;
      }
    }
    showToast({ message: describeBatchDelete(ok, failed), duration: 4000 });
    selectedIds.value = [];
    if (!recordings.value.length || ok === ids.length) selecting.value = false;
    await loadRecordings();
  };

  const syncPreviewEnabled = () => {
    void ScreenRecordPlugin.setPreview({ enabled: document.visibilityState !== 'hidden' }).catch(() => {});
  };

  onMounted(async () => {
    if (!supported) return;
    try {
      listener = await ScreenRecordPlugin.addListener('recordStatus', (s: RecordStatus) => apply(s));
      // 畫面重開時錄影可能仍在進行（服務與畫面各自存活）
      previewListener = await ScreenRecordPlugin.addListener('recordPreview', (e: { image?: unknown }) => {
        const img = sanitizePreviewImage(e?.image);
        if (img && previewVisible.value) previewImage.value = img;
      });
      apply(await ScreenRecordPlugin.getStatus());
      // 畫面可見才需要預覽；退到背景時通知原生端停止擷取縮圖，省電
      syncPreviewEnabled();
      document.addEventListener('visibilitychange', syncPreviewEnabled);
    } catch (e) {
      console.error('初始化螢幕錄影失敗', e);
    }
  });

  onUnmounted(() => {
    if (ticker) clearInterval(ticker);
    ticker = null;
    void listener?.remove();
    void previewListener?.remove();
    document.removeEventListener('visibilitychange', syncPreviewEnabled);
  });

  return { supported, recording, active, buttonLabel, busy, toggle, recordWeb, previewVisible, previewStage, previewImage, tapPreview,
    recordings, recordingsLoading, loadRecordings, playRecording, deleteRecording,
    selecting, selectedIds, allSelected, toggleSelecting, toggleSelected, toggleSelectAll, deleteSelected };
}
