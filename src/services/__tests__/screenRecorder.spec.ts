import { describe, it, expect } from 'vitest';

import {
  buildRecordingFileName,
  formatElapsed,
  buildFfmpegArgs,
  createScreenRecorder,
  STARTUP_GRACE_MS,
  STOP_TIMEOUT_MS,
  type RecorderChild,
  type RecorderDeps,
  type RecorderState,
} from '../screenRecorder';

describe('buildRecordingFileName', () => {
  it('以本機時間組成 AVD錄影_yyyyMMdd_HHmmss.mp4', () => {
    expect(buildRecordingFileName(new Date(2026, 11, 15, 16, 30, 45))).toBe('AVD錄影_20261215_163045.mp4');
  });
  it('月日時分秒補零', () => {
    expect(buildRecordingFileName(new Date(2026, 0, 2, 3, 4, 5))).toBe('AVD錄影_20260102_030405.mp4');
  });
});

describe('formatElapsed', () => {
  it('未滿一小時為 mm:ss', () => {
    expect(formatElapsed(0)).toBe('00:00');
    expect(formatElapsed(65)).toBe('01:05');
    expect(formatElapsed(3599)).toBe('59:59');
  });
  it('滿一小時為 h:mm:ss', () => {
    expect(formatElapsed(3600)).toBe('1:00:00');
    expect(formatElapsed(3725)).toBe('1:02:05');
  });
  it('負數、NaN 視為 0，小數無條件捨去', () => {
    expect(formatElapsed(-5)).toBe('00:00');
    expect(formatElapsed(NaN)).toBe('00:00');
    expect(formatElapsed(9.9)).toBe('00:09');
  });
});

describe('buildFfmpegArgs', () => {
  const out = 'C:/Users/me/Downloads/AVD/錄影/a.mp4';
  it('ddagrab：lavfi 輸入、hwdownload、輸出為最後一個參數', () => {
    const args = buildFfmpegArgs('ddagrab', out);
    expect(args).toContain('lavfi');
    expect(args.join(' ')).toContain('ddagrab=output_idx=0:framerate=30:draw_mouse=1');
    expect(args[args.indexOf('-vf') + 1]).toContain('hwdownload,format=bgra');
    expect(args[args.length - 1]).toBe(out);
  });
  it('gdigrab：desktop 輸入，不含 hwdownload', () => {
    const args = buildFfmpegArgs('gdigrab', out);
    expect(args).toContain('gdigrab');
    expect(args).toContain('desktop');
    expect(args[args.indexOf('-vf') + 1]).not.toContain('hwdownload');
  });
  it.each(['ddagrab', 'gdigrab'] as const)('%s：H.264 yuv420p、偶數寬高、faststart、無音訊', (engine) => {
    const args = buildFfmpegArgs(engine, out);
    expect(args[args.indexOf('-c:v') + 1]).toBe('libx264');
    expect(args[args.indexOf('-vf') + 1]).toContain('trunc(iw/2)*2:trunc(ih/2)*2');
    expect(args[args.indexOf('-vf') + 1]).toContain('format=yuv420p');
    expect(args[args.indexOf('-movflags') + 1]).toBe('+faststart');
    expect(args).toContain('-an');
    expect(args).toContain('-y');
  });
});

// ---- 狀態機（以假的 ffmpeg 行程與可手動推進的計時器測試）----

interface FakeProc {
  args: string[];
  written: string[];
  killed: boolean;
  exit(code: number | null): void;
  stderr(line: string): void;
  child: RecorderChild;
}

function setup(opts: { writeFails?: boolean } = {}) {
  const procs: FakeProc[] = [];
  const timers: { fn: () => void; ms: number; id: number; done: boolean }[] = [];
  let timerId = 0;
  const states: RecorderState[] = [];
  const saved: string[] = [];
  const errors: string[] = [];

  const deps: RecorderDeps = {
    async spawn(args, handlers) {
      const proc: FakeProc = {
        args,
        written: [],
        killed: false,
        exit: (code) => handlers.onExit(code),
        stderr: (line) => handlers.onStderr(line),
        child: {
          async write(data) {
            if (opts.writeFails) throw new Error('stdin closed');
            proc.written.push(data);
          },
          async kill() {
            proc.killed = true;
          },
        },
      };
      procs.push(proc);
      return proc.child;
    },
    async prepareOutputDir() {
      return 'C:/Downloads/AVD/錄影/';
    },
    now: () => new Date(2026, 11, 15, 16, 30, 45),
    setTimer: (fn, ms) => {
      const t = { fn, ms, id: ++timerId, done: false };
      timers.push(t);
      return t.id;
    },
    clearTimer: (h) => {
      const t = timers.find((x) => x.id === h);
      if (t) t.done = true;
    },
  };

  const recorder = createScreenRecorder(deps, {
    onStateChange: (s) => states.push(s),
    onSaved: (p) => saved.push(p),
    onError: (m) => errors.push(m),
  });

  /** 觸發指定毫秒數的計時器（寬限期或停止逾時）。 */
  const fire = (ms: number) => {
    const t = timers.find((x) => !x.done && x.ms === ms);
    if (!t) throw new Error(`沒有 ${ms}ms 的計時器`);
    t.done = true;
    t.fn();
  };
  const flush = () => new Promise((r) => setTimeout(r, 0));

  return { recorder, procs, states, saved, errors, fire, flush };
}

describe('createScreenRecorder', () => {
  it('開始：先用 ddagrab，撐過寬限期即為錄影中', async () => {
    const t = setup();
    const p = t.recorder.toggle();
    await t.flush();
    expect(t.procs).toHaveLength(1);
    expect(t.procs[0].args.join(' ')).toContain('ddagrab');
    t.fire(STARTUP_GRACE_MS);
    expect(await p).toBe('started');
    expect(t.recorder.state).toBe('recording');
    // 檔名與路徑（結尾斜線不重複）
    expect(t.procs[0].args.at(-1)).toBe('C:/Downloads/AVD/錄影/AVD錄影_20261215_163045.mp4');
  });

  it('停止：送出 q，ffmpeg 以 0 結束才算存檔成功', async () => {
    const t = setup();
    const start = t.recorder.toggle();
    await t.flush();
    t.fire(STARTUP_GRACE_MS);
    await start;

    const stop = t.recorder.toggle();
    await t.flush();
    expect(t.recorder.state).toBe('stopping');
    expect(t.procs[0].written).toEqual(['q']);
    t.procs[0].exit(0);
    expect(await stop).toBe('stopped');
    expect(t.recorder.state).toBe('idle');
    expect(t.saved).toEqual(['C:/Downloads/AVD/錄影/AVD錄影_20261215_163045.mp4']);
    expect(t.errors).toEqual([]);
    expect(t.states).toEqual(['recording', 'stopping', 'idle']);
  });

  it('ddagrab 寬限期內失敗：改用 gdigrab 重試，使用者不需操作', async () => {
    const t = setup();
    const p = t.recorder.toggle();
    await t.flush();
    t.procs[0].stderr('Failed to create duplication');
    t.procs[0].exit(1);
    await t.flush();
    expect(t.procs).toHaveLength(2);
    expect(t.procs[1].args).toContain('gdigrab');
    t.fire(STARTUP_GRACE_MS);
    expect(await p).toBe('started');
    expect(t.errors).toEqual([]);
    expect(t.recorder.state).toBe('recording');
  });

  it('兩種擷取方式都失敗：回到閒置並附 ffmpeg 錯誤摘要', async () => {
    const t = setup();
    const p = t.recorder.toggle();
    await t.flush();
    t.procs[0].exit(1);
    await t.flush();
    t.procs[1].stderr('Could not capture');
    t.procs[1].exit(1);
    expect(await p).toBe('ignored');
    expect(t.recorder.state).toBe('idle');
    expect(t.errors).toHaveLength(1);
    expect(t.errors[0]).toContain('Could not capture');
    expect(t.states).toEqual(['recording', 'idle']);
  });

  it('停止中再按：被忽略，不重複送 q', async () => {
    const t = setup();
    const start = t.recorder.toggle();
    await t.flush();
    t.fire(STARTUP_GRACE_MS);
    await start;

    const stop = t.recorder.toggle();
    await t.flush();
    expect(await t.recorder.toggle()).toBe('ignored');
    expect(t.procs[0].written).toEqual(['q']);
    t.procs[0].exit(0);
    await stop;
  });

  it('開始中（寬限期）連按：被忽略，不會多開 ffmpeg', async () => {
    const t = setup();
    const p = t.recorder.toggle();
    await t.flush();
    expect(await t.recorder.toggle()).toBe('ignored');
    expect(t.procs).toHaveLength(1);
    t.fire(STARTUP_GRACE_MS);
    await p;
  });

  it('停止逾時：強制終止並提示檔案可能損壞', async () => {
    const t = setup({ writeFails: true });
    const start = t.recorder.toggle();
    await t.flush();
    t.fire(STARTUP_GRACE_MS);
    await start;

    const stop = t.recorder.toggle();
    await t.flush();
    t.fire(STOP_TIMEOUT_MS);
    await stop;
    expect(t.procs[0].killed).toBe(true);
    expect(t.recorder.state).toBe('idle');
    expect(t.saved).toEqual([]);
    expect(t.errors[0]).toContain('逾時');
  });

  it('停止時 ffmpeg 以非 0 結束：回報錯誤而不是存檔成功', async () => {
    const t = setup();
    const start = t.recorder.toggle();
    await t.flush();
    t.fire(STARTUP_GRACE_MS);
    await start;
    const stop = t.recorder.toggle();
    await t.flush();
    t.procs[0].stderr('disk full');
    t.procs[0].exit(1);
    await stop;
    expect(t.saved).toEqual([]);
    expect(t.errors[0]).toContain('disk full');
  });

  it('錄製中 ffmpeg 自己結束：回到閒置並提示中斷，之後可重新開始', async () => {
    const t = setup();
    const start = t.recorder.toggle();
    await t.flush();
    t.fire(STARTUP_GRACE_MS);
    await start;

    t.procs[0].stderr('device lost');
    t.procs[0].exit(1);
    expect(t.recorder.state).toBe('idle');
    expect(t.errors[0]).toContain('錄影中斷');
    expect(t.errors[0]).toContain('device lost');

    const again = t.recorder.toggle();
    await t.flush();
    expect(t.procs).toHaveLength(2);
    t.fire(STARTUP_GRACE_MS);
    expect(await again).toBe('started');
  });

  it('spawn 丟出例外：回到閒置並提示', async () => {
    const t = setup();
    const failing = createScreenRecorder(
      {
        spawn: async () => {
          throw new Error('sidecar not found');
        },
        prepareOutputDir: async () => 'C:/x',
        now: () => new Date(2026, 0, 1),
      },
      { onError: (m) => t.errors.push(m) },
    );
    expect(await failing.toggle()).toBe('ignored');
    expect(failing.state).toBe('idle');
    expect(t.errors[0]).toContain('sidecar not found');
  });

  it('無法建立資料夾：不啟動 ffmpeg', async () => {
    const errors: string[] = [];
    let spawned = 0;
    const r = createScreenRecorder(
      {
        spawn: async () => {
          spawned++;
          throw new Error('不該被呼叫');
        },
        prepareOutputDir: async () => {
          throw new Error('permission denied');
        },
        now: () => new Date(),
      },
      { onError: (m) => errors.push(m) },
    );
    expect(await r.toggle()).toBe('ignored');
    expect(spawned).toBe(0);
    expect(errors[0]).toContain('permission denied');
  });
});
