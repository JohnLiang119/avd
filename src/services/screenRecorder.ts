/**
 * 螢幕錄影（F8）：純函式與可測試的錄影狀態機。
 *
 * 實際錄影由隨附的 ffmpeg 側載程式完成；這裡只決定參數、檔名與狀態轉換，
 * 與 Tauri 的接線在 `useScreenRecorder.ts`（screen-record-f8 design.md D1、D3、D4、D5）。
 */

/** 擷取方式：ddagrab 優先（不受顯示縮放影響），gdigrab 備援。 */
export type CaptureEngine = 'ddagrab' | 'gdigrab';

export type RecorderState = 'idle' | 'recording' | 'stopping';

export const RECORD_FPS = 30;
/** 開始後這段時間內 ffmpeg 就以非 0 結束，視為「此擷取方式不可用」，改用下一個。 */
export const STARTUP_GRACE_MS = 3000;
/** 送出 q 後最多等這麼久，仍未結束才強制終止。 */
export const STOP_TIMEOUT_MS = 10000;
/** 保留給錯誤訊息的 ffmpeg stderr 行數。 */
const STDERR_TAIL_LINES = 6;

const pad = (n: number, width = 2) => String(n).padStart(width, '0');

/** `AVD錄影_20261215_163045.mp4`（以本機時間命名）。 */
export function buildRecordingFileName(date: Date): string {
  const d = `${date.getFullYear()}${pad(date.getMonth() + 1)}${pad(date.getDate())}`;
  const t = `${pad(date.getHours())}${pad(date.getMinutes())}${pad(date.getSeconds())}`;
  return `AVD錄影_${d}_${t}.mp4`;
}

/** 已錄製秒數 → `mm:ss`，滿一小時為 `h:mm:ss`。負數與 NaN 視為 0。 */
export function formatElapsed(totalSeconds: number): string {
  const s = Number.isFinite(totalSeconds) && totalSeconds > 0 ? Math.floor(totalSeconds) : 0;
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = s % 60;
  return h > 0 ? `${h}:${pad(m)}:${pad(sec)}` : `${pad(m)}:${pad(sec)}`;
}

/**
 * 組出 ffmpeg 參數。輸出寬高以 scale 裁成偶數（H.264 yuv420p 的限制）。
 * ddagrab 的畫面在 GPU 記憶體裡，須先 hwdownload 才能交給 libx264。
 */
export function buildFfmpegArgs(engine: CaptureEngine, outputPath: string): string[] {
  const input =
    engine === 'ddagrab'
      ? ['-f', 'lavfi', '-i', `ddagrab=output_idx=0:framerate=${RECORD_FPS}:draw_mouse=1`]
      : ['-f', 'gdigrab', '-framerate', String(RECORD_FPS), '-draw_mouse', '1', '-i', 'desktop'];
  const filter =
    engine === 'ddagrab'
      ? 'hwdownload,format=bgra,scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p'
      : 'scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p';
  return [
    '-hide_banner',
    '-loglevel', 'error',
    ...input,
    '-vf', filter,
    '-c:v', 'libx264',
    '-preset', 'veryfast',
    '-crf', '23',
    '-an',
    '-movflags', '+faststart',
    '-y',
    outputPath,
  ];
}

// ---- 狀態機 ----

/** 以執行中的 ffmpeg 子行程為準的最小介面（測試時以假物件取代）。 */
export interface RecorderChild {
  /** 對 stdin 寫入文字；ffmpeg 收到 `q` 會乾淨結束。 */
  write(data: string): Promise<void>;
  kill(): Promise<void>;
}

export interface RecorderDeps {
  /** 啟動 ffmpeg。`onExit` 在行程結束時呼叫（code 為結束碼，被強制終止時為 null）。 */
  spawn(
    args: string[],
    handlers: { onExit(code: number | null): void; onStderr(line: string): void },
  ): Promise<RecorderChild>;
  /** 回傳輸出資料夾（含建立）。 */
  prepareOutputDir(): Promise<string>;
  now(): Date;
  /** 可測試的計時器；預設用 setTimeout。 */
  setTimer?(fn: () => void, ms: number): unknown;
  clearTimer?(handle: unknown): void;
}

export interface RecorderEvents {
  onStateChange?(state: RecorderState): void;
  /** 錄影成功存檔。 */
  onSaved?(filePath: string, fileName: string): void;
  /** 錄影失敗或中斷；message 已是給使用者看的文字。 */
  onError?(message: string): void;
}

export interface ScreenRecorder {
  readonly state: RecorderState;
  /** 閒置→開始；錄製中→停止；停止中→忽略。回傳這次實際做了什麼。 */
  toggle(): Promise<'started' | 'stopped' | 'ignored'>;
}

const joinPath = (dir: string, name: string) => `${dir.replace(/[/\\]+$/, '')}/${name}`;

export function createScreenRecorder(deps: RecorderDeps, events: RecorderEvents = {}): ScreenRecorder {
  const setTimer = deps.setTimer ?? ((fn, ms) => setTimeout(fn, ms));
  const clearTimer = deps.clearTimer ?? ((h) => clearTimeout(h as ReturnType<typeof setTimeout>));

  let state: RecorderState = 'idle';
  let busy = false; // start()／stop() 進行中也要擋掉連按
  let child: RecorderChild | null = null;
  let filePath = '';
  let fileName = '';
  let stderrTail: string[] = [];

  // ---- 行程結束訊號 ----
  // phase 決定「行程結束」代表什麼：starting＝擷取方式不可用、running＝意外中斷、stopping＝正常收尾。
  let phase: 'none' | 'starting' | 'running' | 'stopping' = 'none';
  let exited: { code: number | null } | null = null;
  let exitHook: ((code: number | null) => void) | null = null;

  const setState = (next: RecorderState) => {
    if (state === next) return;
    state = next;
    events.onStateChange?.(next);
  };

  const tail = () => stderrTail.join('\n').trim();

  function onChildExit(code: number | null) {
    exited = { code };
    if (exitHook) {
      const hook = exitHook;
      exitHook = null;
      hook(code);
    } else if (phase === 'running') {
      handleUnexpectedExit(code);
    }
  }

  /** 等行程結束；逾時回傳 'timeout'。行程若已結束，立即回傳。 */
  function waitExit(ms: number): Promise<number | null | 'timeout'> {
    return new Promise((resolve) => {
      if (exited) return resolve(exited.code);
      const handle = setTimer(() => {
        exitHook = null;
        resolve('timeout');
      }, ms);
      exitHook = (code) => {
        clearTimer(handle);
        resolve(code);
      };
    });
  }

  /** 啟動單一擷取方式；若在寬限期內就結束，回傳 false 讓呼叫端換下一個。 */
  async function launch(engine: CaptureEngine): Promise<boolean> {
    stderrTail = [];
    exited = null;
    exitHook = null;
    phase = 'starting';
    child = await deps.spawn(buildFfmpegArgs(engine, filePath), {
      onStderr: (line) => {
        stderrTail.push(line);
        if (stderrTail.length > STDERR_TAIL_LINES) stderrTail.shift();
      },
      onExit: onChildExit,
    });
    const result = await waitExit(STARTUP_GRACE_MS);
    if (result === 'timeout') {
      phase = 'running'; // 撐過寬限期，視為錄影中
      return true;
    }
    child = null;
    phase = 'none';
    return false;
  }

  function handleUnexpectedExit(code: number | null) {
    child = null;
    phase = 'none';
    setState('idle');
    const detail = tail();
    events.onError?.(`錄影中斷（ffmpeg 結束碼 ${code ?? '未知'}）${detail ? `：${detail}` : ''}`);
  }

  async function start(): Promise<'started' | 'ignored'> {
    let dir: string;
    try {
      dir = await deps.prepareOutputDir();
    } catch (e) {
      events.onError?.(`無法建立錄影資料夾：${e instanceof Error ? e.message : String(e)}`);
      return 'ignored';
    }
    fileName = buildRecordingFileName(deps.now());
    filePath = joinPath(dir, fileName);

    // 先顯示為錄製中（寬限期內按鈕就有回應），ffmpeg 失敗再退回。
    setState('recording');
    for (const engine of ['ddagrab', 'gdigrab'] as CaptureEngine[]) {
      let ok: boolean;
      try {
        ok = await launch(engine);
      } catch (e) {
        phase = 'none';
        setState('idle');
        events.onError?.(`無法啟動錄影：${e instanceof Error ? e.message : String(e)}`);
        return 'ignored';
      }
      if (ok) return 'started';
    }
    setState('idle');
    const detail = tail();
    events.onError?.(`無法開始錄影${detail ? `：${detail}` : ''}`);
    return 'ignored';
  }

  async function stop(): Promise<'stopped' | 'ignored'> {
    const current = child;
    if (!current) {
      setState('idle');
      return 'ignored';
    }
    setState('stopping');
    phase = 'stopping';
    // 先掛上等待再送 q，免得行程在 write 回來前就已結束而漏掉訊號
    const waiting = waitExit(STOP_TIMEOUT_MS);
    current.write('q').catch(() => {
      // stdin 寫入失敗：等逾時後強制終止
    });
    const code = await waiting;

    if (code === 'timeout') {
      try {
        await current.kill();
      } catch {
        /* 行程可能已結束 */
      }
    }
    child = null;
    phase = 'none';
    setState('idle');
    if (code === 0) {
      events.onSaved?.(filePath, fileName);
    } else {
      const detail = tail();
      events.onError?.(
        code === 'timeout'
          ? '停止錄影逾時，已強制結束，檔案可能無法播放'
          : `錄影結束時發生錯誤（結束碼 ${code ?? '未知'}）${detail ? `：${detail}` : ''}`,
      );
    }
    return 'stopped';
  }

  return {
    get state() {
      return state;
    },
    async toggle() {
      if (busy || state === 'stopping') return 'ignored';
      busy = true;
      try {
        return state === 'recording' ? await stop() : await start();
      } finally {
        busy = false;
      }
    },
  };
}
