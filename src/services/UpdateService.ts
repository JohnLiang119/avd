import { registerPlugin } from '@capacitor/core';
import { isTauri } from './DownloadService';
import { pickApkAsset, versionFromTag, type ApkAsset } from './releaseAssets';
import { downloadDir } from '@tauri-apps/api/path';
import { invoke } from '@tauri-apps/api/core';
import { listen } from '@tauri-apps/api/event';
import { open as openShell } from '@tauri-apps/plugin-shell';

const YoutubeDlPlugin = registerPlugin<any>('YoutubeDl');

export interface UpdateInfo {
  hasUpdate: boolean;
  latestVersion: string;
  currentVersion: string;
  releaseTitle: string;
  releaseNotes: string;
  downloadUrl: string;
  assetName: string;
  htmlUrl: string;
}

export interface DownloadProgress {
  percent: number;
  downloadedBytes: number;
  totalBytes: number;
}

/**
 * 比較兩組版本號 (SemVer: 如 1.0.1 vs 1.0.0)
 * 回傳:
 *   1  -> v1 > v2 (有新版本)
 *   0  -> v1 == v2 (相同)
 *  -1  -> v1 < v2 (更舊)
 */
export function compareSemVer(v1: string, v2: string): number {
  const parse = (v: string) =>
    v.replace(/^[^\d]*/, '')
      .split('.')
      .map(part => parseInt(part, 10) || 0);

  const p1 = parse(v1);
  const p2 = parse(v2);
  const len = Math.max(p1.length, p2.length);

  for (let i = 0; i < len; i++) {
    const num1 = p1[i] || 0;
    const num2 = p2[i] || 0;
    if (num1 > num2) return 1;
    if (num1 < num2) return -1;
  }
  return 0;
}

/**
 * GitHub 最新發布頁。更新失敗時的「在瀏覽器開啟下載」指向這裡；「分享下載連結」的
 * QR code 優先指向最新 APK 本身（見 fetchLatestApk），查不到時才退回這個頁面。
 */
export const LATEST_RELEASE_URL = 'https://github.com/JohnLiang119/avd/releases/latest';

const LATEST_RELEASE_API_URL = 'https://api.github.com/repos/JohnLiang119/avd/releases/latest';

/** 最新版 APK 的下載資訊，供「分享下載連結」的 QR code 使用。 */
export interface LatestApk extends ApkAsset {
  version: string;
}

export const UpdateService = {
  /**
   * 檢查 GitHub Releases 是否有新版本
   * @param currentVersion 目前本機版本號 (例如 1.0.0)
   * @param timeoutMs 超時時間 (預設 5000ms)
   */
  async checkForUpdates(currentVersion: string, timeoutMs = 5000): Promise<UpdateInfo> {
    const defaultResult: UpdateInfo = {
      hasUpdate: false,
      latestVersion: currentVersion,
      currentVersion,
      releaseTitle: '',
      releaseNotes: '',
      downloadUrl: '',
      assetName: '',
      htmlUrl: LATEST_RELEASE_URL
    };

    try {
      const controller = new AbortController();
      const timeoutId = setTimeout(() => controller.abort(), timeoutMs);

      const isTestMode = localStorage.getItem('avd_test_mode_enabled') === 'true';
      const apiUrl = isTestMode 
        ? 'https://api.github.com/repos/JohnLiang119/avd/releases'
        : 'https://api.github.com/repos/JohnLiang119/avd/releases/latest';

      const resp = await fetch(apiUrl, {
        signal: controller.signal,
        headers: {
          'Accept': 'application/vnd.github.v3+json'
        }
      });
      clearTimeout(timeoutId);

      if (!resp.ok) {
        return defaultResult;
      }

      const data = await resp.json();
      const release = isTestMode ? (Array.isArray(data) && data.length > 0 ? data[0] : null) : data;

      if (!release) {
        return defaultResult;
      }

      const tagName = release.tag_name || '';
      const remoteVersion = tagName.replace(/^[^\d]*/, '');

      if (!remoteVersion) {
        return defaultResult;
      }

      const isNewer = compareSemVer(remoteVersion, currentVersion) > 0;
      if (!isNewer) {
        return defaultResult;
      }

      // 依目前平台尋找對應的安裝檔
      const assets: any[] = release.assets || [];
      let targetAsset: any = null;

      if (isTauri()) {
        // Windows: 優先找 .msi
        targetAsset = assets.find(a => a.name?.toLowerCase().endsWith('.msi')) ||
                      assets.find(a => a.name?.toLowerCase().endsWith('.exe'));
      } else {
        // Android: 找 AVD 本身的 .apk（不會選到電視接收端 TVReceiver_*.apk）
        const apk = pickApkAsset(assets);
        targetAsset = apk ? { name: apk.name, browser_download_url: apk.url } : null;
      }

      const downloadUrl = targetAsset ? targetAsset.browser_download_url : (release.html_url || '');
      const assetName = targetAsset ? targetAsset.name : '';

      return {
        hasUpdate: true,
        latestVersion: remoteVersion,
        currentVersion,
        releaseTitle: release.name || `v${remoteVersion}`,
        releaseNotes: release.body || '暫無更新說明。',
        downloadUrl,
        assetName,
        htmlUrl: release.html_url || defaultResult.htmlUrl
      };
    } catch (e) {
      // 離線、逾時或連線失敗，靜默返回無更新
      return defaultResult;
    }
  },

  /**
   * 查詢 GitHub 最新正式版（不含 pre-release）的 APK 下載網址。
   *
   * 與 checkForUpdates 分開：後者在「不是新版」時刻意不回傳網址，而分享連結
   * 正是使用者已在最新版時最常用的情境。離線、逾時、找不到 APK 一律回傳 null，
   * 由呼叫端退回發布頁 —— 不拋例外。
   */
  async fetchLatestApk(timeoutMs = 5000): Promise<LatestApk | null> {
    try {
      const controller = new AbortController();
      const timeoutId = setTimeout(() => controller.abort(), timeoutMs);
      const resp = await fetch(LATEST_RELEASE_API_URL, {
        signal: controller.signal,
        headers: { 'Accept': 'application/vnd.github.v3+json' },
      });
      clearTimeout(timeoutId);
      if (!resp.ok) return null;

      const release = await resp.json();
      const asset = pickApkAsset(release?.assets);
      if (!asset) return null;
      return { ...asset, version: versionFromTag(release?.tag_name) };
    } catch (e) {
      return null;
    }
  },

  /**
   * 下載並自動叫起各平台原生安裝程序。
   *
   * Android 回傳已下載 APK 的路徑：系統安裝畫面可能被壓在後面（小米 HyperOS），
   * 前端據此提供「重新開啟安裝」而不必重新下載。Windows 回傳 null。
   */
  async downloadAndInstall(
    updateInfo: UpdateInfo,
    onProgress: (progress: DownloadProgress) => void
  ): Promise<string | null> {
    if (!updateInfo.downloadUrl) {
      throw new Error('找不到可用的安裝檔下載連結');
    }

    if (!isTauri()) {
      // Android 流程
      // 1. 先完成 listener 註冊，確保不漏接任何進度事件
      const listenerHandle = await YoutubeDlPlugin.addListener(
        'updateDownloadProgress',
        (data: any) => {
          onProgress({
            percent: data.percent || 0,
            downloadedBytes: data.downloadedBytes || 0,
            totalBytes: data.totalBytes || 0
          });
        }
      );

      const cleanup = () => {
        if (listenerHandle && listenerHandle.remove) {
          listenerHandle.remove();
        }
      };

      try {
        const fileName = updateInfo.assetName || `AVD_${updateInfo.latestVersion}.apk`;

        const res = await YoutubeDlPlugin.downloadUpdateFile({
          url: updateInfo.downloadUrl,
          fileName
        });

        // 下載完成，強制發送 100% 進度
        onProgress({ percent: 100, downloadedBytes: 0, totalBytes: 0 });

        // 等待 1.5 秒讓使用者看到 100% 完成狀態
        await new Promise(r => setTimeout(r, 1500));

        cleanup();

        const filePath = res.filePath;
        if (!filePath) {
          throw new Error('下載完成但未取得檔案路徑');
        }

        // 喚起系統安裝 Intent
        await YoutubeDlPlugin.installApk({ filePath });
        return filePath;
      } catch (err: any) {
        cleanup();
        throw err;
      }
    } else {
      // Windows 流程：透過 Rust 原生呼叫 ureq 下載，徹底解決 WebView2 CORS 限制與 GitHub 轉址問題
      let unlisten: (() => void) | null = null;
      try {
        const fileName = updateInfo.assetName || `AVD_${updateInfo.latestVersion}.msi`;
        const rawDownDir = await downloadDir();
        const downDir = rawDownDir.replace(/[/\\]+$/, '');
        const targetPath = `${downDir}/${fileName}`;

        unlisten = await listen<any>('updateDownloadProgress', (event) => {
          const data = event.payload;
          if (data) {
            onProgress({
              percent: data.percent || 0,
              downloadedBytes: data.downloadedBytes || 0,
              totalBytes: data.totalBytes || 0
            });
          }
        });

        await invoke('download_win_update_file', {
          url: updateInfo.downloadUrl,
          filePath: targetPath
        });

        // 下載完成，強制發送 100% 進度
        onProgress({ percent: 100, downloadedBytes: 0, totalBytes: 0 });

        // 等待 1.5 秒讓使用者看到 100% 完成狀態
        await new Promise(r => setTimeout(r, 1500));

        if (unlisten) {
          unlisten();
          unlisten = null;
        }

        // 透過 Rust 執行 msiexec 安裝並重啟
        await invoke('install_win_msi', { msiPath: targetPath });
      } catch (e: any) {
        if (unlisten) unlisten();
        throw new Error(`Windows 更新失敗: ${e.message || String(e)}`);
      }
      return null;
    }
  },

  /** 以已下載的 APK 再叫起一次系統安裝程式（Android）。 */
  async installDownloadedApk(filePath: string): Promise<void> {
    await YoutubeDlPlugin.installApk({ filePath });
  },

  /**
   * 在外部瀏覽器開啟 Release 頁面（備用下載）
   */
  async openReleasePage(url: string): Promise<void> {
    if (isTauri()) {
      try {
        await openShell(url);
      } catch (e) {
        window.open(url, '_blank');
      }
    } else {
      window.open(url, '_system');
    }
  }
};
