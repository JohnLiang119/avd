package com.mattpocock.avd.tvreceiver;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.util.Log;
import android.view.Surface;

import com.mattpocock.avd.camstream.CamStream;

import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一支手機的連線：讀訊息、以硬體解碼器即時顯示（OpenSpec live-camera-hotspot design.md D3）。
 *
 * 讀取執行緒收到影格就送進解碼器；另一條執行緒一有輸出就立刻顯示，不依時間戳排程。
 * 解碼器需要畫面（Surface）與 SPS/PPS 才建立；畫面還沒準備好時只讀不解，等下一個關鍵影格再開始。
 */
final class ReceiverSession {

    private static final String TAG = ReceiverService.TAG;

    /** 畫面格式（手機的 FORMAT 訊息）。 */
    static final class Format {
        final int width;
        final int height;
        final int rotation;
        final boolean mirror;

        Format(int width, int height, int rotation, boolean mirror) {
            this.width = width;
            this.height = height;
            this.rotation = rotation;
            this.mirror = mirror;
        }
    }

    interface Listener {
        void onFormat(Format format);

        void onRecording(boolean recording);

        void onFirstFrame();

        void onEnded(String reason);
    }

    /**
     * 送解碼器的佇列上限（60 fps 約 0.5 秒）；超過就丟到下一個關鍵影格（live-camera-4k D4）。
     * 影像等聲音時（screen-mirror-av-sync D3）解碼輸入會暫時累積，所以比 1.0.172 的 15 大。
     */
    private static final int MAX_PENDING_FRAMES = 30;
    /** 等聲音時每隔多久重新查一次聲音時鐘。 */
    private static final long SYNC_POLL_MS = 5;
    /** 一格最多等這麼久（避免聲音時鐘異常時卡住畫面）。 */
    private static final long SYNC_MAX_WAIT_MS = 1000;
    /** 有輸入卻超過這麼久沒有輸出，視為解碼停滯並記錄錯誤。 */
    private static final long STALL_MS = 1000;

    private final Socket socket;
    private final Object codecLock = new Object();
    private final LinkedBlockingQueue<CamStream.Frame> pending = new LinkedBlockingQueue<>();
    private volatile Listener listener;
    private volatile boolean closed;
    /** 佇列被清掉後，接收端要等到下一個關鍵影格才再收。 */
    private volatile boolean dropUntilKey;

    private Surface surface;
    private volatile MediaCodec decoder;
    private int decoderWidth;
    private int decoderHeight;
    private byte[] config;
    private Format format;
    private boolean recording;
    private boolean waitKeyFrame = true;
    private volatile boolean firstFrameShown;
    /** 投螢幕的聲音（screen-mirror-audio）；手機沒送聲音時為 null。 */
    private volatile AudioPlayer audio;
    private final AvSync.Stats syncStats = new AvSync.Stats();

    // 每秒統計（live-camera-4k）
    private final AtomicInteger statFramesIn = new AtomicInteger();
    private final AtomicInteger statFramesOut = new AtomicInteger();
    private final AtomicInteger statDropped = new AtomicInteger();
    private final AtomicLong statBytes = new AtomicLong();
    private volatile long lastInputMs;
    private volatile long lastOutputMs;
    private volatile long decoderStartMs;

    ReceiverSession(Socket socket) {
        this.socket = socket;
    }

    void start() {
        new Thread(this::readLoop, "avd-receiver-read").start();
        new Thread(this::feedLoop, "avd-receiver-feed").start();
        new Thread(this::statsLoop, "avd-receiver-stats").start();
    }

    /** 設定監聽者並補送目前狀態。 */
    void setListener(Listener l) {
        listener = l;
        if (l == null) return;
        Format f;
        boolean rec;
        synchronized (codecLock) {
            f = format;
            rec = recording;
        }
        if (f != null) l.onFormat(f);
        l.onRecording(rec);
        if (firstFrameShown) l.onFirstFrame();
        if (closed) l.onEnded("連線已結束");
    }

    boolean isClosed() {
        return closed;
    }

    /** 畫面準備好（或消失，傳 null）。 */
    void setSurface(Surface s) {
        synchronized (codecLock) {
            surface = s;
            firstFrameShown = false;
            rebuildDecoderLocked();
        }
    }

    void close(String reason) {
        if (closed) return;
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        pending.clear();
        synchronized (codecLock) {
            releaseDecoderLocked();
        }
        releaseAudio();
        ReceiverService.clearIf(this);
        Log.i(TAG, "連線結束：" + reason);
        Listener l = listener;
        if (l != null) l.onEnded(reason);
    }

    // ---- 接收（只讀網路，不等解碼器）----

    private void readLoop() {
        String reason = "手機已斷線";
        try {
            InputStream raw = socket.getInputStream();
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw, 256 * 1024));
            while (!closed) {
                CamStream.Message m = CamStream.readMessage(in);
                statBytes.addAndGet(5L + m.payload.length);
                switch (m.type) {
                    case CamStream.TYPE_FORMAT:
                        onFormat(new JSONObject(new String(m.payload, StandardCharsets.UTF_8)));
                        break;
                    case CamStream.TYPE_CONFIG:
                        Log.i(TAG, "收到 SPS/PPS " + m.payload.length + " bytes");
                        pending.clear(); // 舊格式的影格不能送進新解碼器
                        synchronized (codecLock) {
                            config = m.payload;
                            rebuildDecoderLocked();
                        }
                        break;
                    case CamStream.TYPE_FRAME:
                        onFrame(CamStream.decodeFrame(m.payload));
                        break;
                    case CamStream.TYPE_STATE: {
                        boolean rec = new JSONObject(new String(m.payload, StandardCharsets.UTF_8))
                                .optBoolean("recording", false);
                        synchronized (codecLock) {
                            recording = rec;
                        }
                        Listener l = listener;
                        if (l != null) l.onRecording(rec);
                        break;
                    }
                    case CamStream.TYPE_AUDIO_CONFIG:
                        onAudioConfig(CamStream.decodeAudioConfig(m.payload));
                        break;
                    case CamStream.TYPE_AUDIO: {
                        AudioPlayer a = audio;
                        if (a != null) a.offer(CamStream.decodeAudio(m.payload));
                        break;
                    }
                    case CamStream.TYPE_BYE:
                        reason = "手機已結束";
                        return;
                    default:
                        // PING 與未知型別：略過（未知型別留給之後的版本擴充）
                        break;
                }
            }
        } catch (Exception e) {
            if (!closed) Log.e(TAG, "讀取中斷：" + e, e);
        } finally {
            close(reason);
        }
    }

    /** 每次手機開始擷取聲音送一次；建立新的播放器（失敗時只顯示畫面）。 */
    private void onAudioConfig(CamStream.AudioConfig config) {
        releaseAudio();
        if (closed || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        try {
            audio = new AudioPlayer(config);
        } catch (Exception e) {
            Log.e(TAG, "無法播放聲音 " + config.sampleRate + " Hz " + config.channels + " 聲道：" + e, e);
        }
    }

    private void releaseAudio() {
        AudioPlayer a = audio;
        audio = null;
        if (a != null) a.release();
    }

    private void onFrame(CamStream.Frame frame) {
        statFramesIn.incrementAndGet();
        if (frame.keyFrame) {
            long now = System.currentTimeMillis();
            if (frame.sendTimeMs != CamStream.NO_TIME) {
                Log.i(TAG, "收到 IDR " + frame.data.length + " bytes 送出時間=" + frame.sendTimeMs
                        + " 延遲=" + (now - frame.sendTimeMs) + "ms（手機與電視時鐘未校正，僅供參考）");
            } else {
                Log.i(TAG, "收到 IDR " + frame.data.length + " bytes（手機未附送出時間）");
            }
        }
        if (dropUntilKey) {
            if (!frame.keyFrame) {
                statDropped.incrementAndGet();
                return;
            }
            dropUntilKey = false;
        }
        if (pending.size() >= MAX_PENDING_FRAMES) {
            int n = pending.size();
            pending.clear();
            statDropped.addAndGet(n);
            Log.w(TAG, "丟格 佇列滿 " + n + " 格，等下一個關鍵影格（解碼跟不上）");
            if (!frame.keyFrame) {
                statDropped.incrementAndGet();
                dropUntilKey = true;
                return;
            }
        }
        pending.offer(frame);
    }

    private void onFormat(JSONObject o) {
        Format f = new Format(o.optInt("width"), o.optInt("height"),
                CamStream.normalizeRotation(o.optInt("rotation")), o.optBoolean("mirror", false));
        Log.i(TAG, "格式 " + f.width + "x" + f.height + " 旋轉 " + f.rotation + (f.mirror ? " 鏡像" : ""));
        synchronized (codecLock) {
            format = f;
            if (decoder != null && (decoderWidth != f.width || decoderHeight != f.height)) rebuildDecoderLocked();
        }
        Listener l = listener;
        if (l != null) l.onFormat(f);
    }

    // ---- 送解碼器（另一條執行緒）----

    private void feedLoop() {
        while (!closed) {
            CamStream.Frame frame;
            try {
                frame = pending.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                return;
            }
            if (frame != null) queueFrame(frame);
        }
    }

    private void queueFrame(CamStream.Frame frame) {
        synchronized (codecLock) {
            MediaCodec codec = decoder;
            if (codec == null || (waitKeyFrame && !frame.keyFrame)) {
                statDropped.incrementAndGet(); // 解碼器還沒準備好，或在等關鍵影格
                return;
            }
            try {
                int index = codec.dequeueInputBuffer(50_000);
                if (index < 0) {
                    // 解碼器忙不過來：丟掉這格，等下一個關鍵影格，避免畫面破碎
                    Log.w(TAG, "解碼器沒有空的輸入緩衝區（50ms），丟到下一個關鍵影格");
                    statDropped.incrementAndGet();
                    waitKeyFrame = true;
                    return;
                }
                ByteBuffer buf = codec.getInputBuffer(index);
                if (buf == null || buf.capacity() < frame.data.length) {
                    Log.e(TAG, "影格 " + frame.data.length + " bytes 超過輸入緩衝區 "
                            + (buf == null ? "null" : String.valueOf(buf.capacity())));
                    codec.queueInputBuffer(index, 0, 0, frame.ptsUs, 0);
                    statDropped.incrementAndGet();
                    waitKeyFrame = true;
                    return;
                }
                buf.clear();
                buf.put(frame.data);
                codec.queueInputBuffer(index, 0, frame.data.length, frame.ptsUs, 0);
                lastInputMs = System.currentTimeMillis();
                waitKeyFrame = false;
            } catch (Exception e) {
                Log.e(TAG, "送入解碼器失敗，重建解碼器：" + e, e);
                statDropped.incrementAndGet();
                rebuildDecoderLocked();
            }
        }
    }

    // ---- 每秒統計 ----

    private void statsLoop() {
        long last = System.currentTimeMillis();
        boolean stallReported = false;
        while (!closed) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            long now = System.currentTimeMillis();
            Log.i(TAG, CamStream.formatStats(statFramesIn.getAndSet(0), statFramesOut.getAndSet(0),
                    statDropped.getAndSet(0), statBytes.getAndSet(0), now - last));
            AudioPlayer a = audio;
            String audioStats = a == null ? null : a.takeStats();
            if (audioStats != null) Log.i(TAG, audioStats);
            // 影音同步（screen-mirror-av-sync D4）
            String[] sync = syncStats.take(pending.size(), a == null ? 0 : a.bufferedMs());
            if (sync[0] != null) Log.i(TAG, sync[0]);
            if (sync[1] != null) Log.w(TAG, sync[1]);
            last = now;
            long in = lastInputMs, out = lastOutputMs;
            // 最近 1 秒還有送進去，但從上次輸出（或解碼器開啟）起已超過 1 秒沒有任何輸出
            boolean stalled = decoder != null && in > out && now - in < STALL_MS
                    && now - Math.max(out, decoderStartMs) > STALL_MS;
            if (stalled && !stallReported) {
                Log.e(TAG, "解碼輸出停滯：最後輸入 " + (now - in) + "ms 前，最後輸出 "
                        + (out == 0 ? "（從未輸出）" : (now - out) + "ms 前"));
            }
            stallReported = stalled;
        }
    }

    /** 釋放舊解碼器，條件齊全時建立新的（電視只能同時開一個硬體解碼器）。 */
    private void rebuildDecoderLocked() {
        releaseDecoderLocked();
        if (closed || surface == null || !surface.isValid() || config == null || format == null) return;
        if (format.width <= 0 || format.height <= 0) return;
        MediaCodec codec = null;
        try {
            String hw = HardwareDecoder.get().name;
            codec = hw.isEmpty() ? MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    : MediaCodec.createByCodecName(hw);
            MediaFormat mf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, format.width, format.height);
            mf.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(1 << 20, format.width * format.height));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) mf.setInteger(MediaFormat.KEY_PRIORITY, 0); // 即時
            byte[][] sets = CamStream.splitParameterSets(config);
            if (sets != null) {
                mf.setByteBuffer("csd-0", ByteBuffer.wrap(sets[0]));
                mf.setByteBuffer("csd-1", ByteBuffer.wrap(sets[1]));
            } else {
                mf.setByteBuffer("csd-0", ByteBuffer.wrap(config));
            }
            codec.configure(mf, surface, null, 0);
            codec.start();
            decoder = codec;
            decoderWidth = format.width;
            decoderHeight = format.height;
            decoderStartMs = System.currentTimeMillis();
            waitKeyFrame = true;
            final MediaCodec drainCodec = codec;
            new Thread(() -> drainLoop(drainCodec), "avd-receiver-drain").start();
            Log.i(TAG, "解碼器：" + codec.getName() + " " + format.width + "x" + format.height + " " + mf);
        } catch (Exception e) {
            Log.e(TAG, "無法建立解碼器 " + format.width + "x" + format.height + "：" + e, e);
            if (codec != null) {
                try {
                    codec.release();
                } catch (Exception ignored) {
                }
            }
            decoder = null;
        }
    }

    private void releaseDecoderLocked() {
        MediaCodec codec = decoder;
        decoder = null;
        if (codec == null) return;
        try {
            codec.stop();
        } catch (Exception e) {
            Log.w(TAG, "停止解碼器失敗：" + e);
        }
        try {
            codec.release();
        } catch (Exception e) {
            Log.w(TAG, "釋放解碼器失敗：" + e);
        }
    }

    /**
     * 以聲音為主時鐘（screen-mirror-av-sync D3）：影格比聲音早超過 40 ms 就等到聲音追上，
     * 晚超過 100 ms 回傳 false（丟掉不顯示）；沒有聲音時鐘時直接顯示。
     */
    private boolean syncToAudio(long ptsUs, MediaCodec codec) {
        AudioPlayer a = audio;
        if (a == null) return true;
        long clock = a.clockUs();
        int action = AvSync.decide(ptsUs, clock);
        if (action == AvSync.WAIT) {
            long deadline = System.currentTimeMillis() + SYNC_MAX_WAIT_MS;
            while (action == AvSync.WAIT && !closed && decoder == codec && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(SYNC_POLL_MS);
                } catch (InterruptedException e) {
                    break;
                }
                clock = a.clockUs();
                action = AvSync.decide(ptsUs, clock);
            }
            if (action == AvSync.WAIT) action = AvSync.SHOW; // 等太久：照樣顯示
        }
        if (clock < 0) return true;
        long diff = ptsUs - clock;
        if (action == AvSync.DROP) {
            syncStats.onLate(diff);
            return false;
        }
        syncStats.onShown(diff); // 差到 1 秒以上也記：log 會看出時間基準不一致
        return true;
    }

    /** 一有輸出就顯示；投螢幕有聲音時依聲音時鐘等待或丟掉過期的格（screen-mirror-av-sync）。 */
    private void drainLoop(MediaCodec codec) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!closed) {
            int index;
            try {
                index = codec.dequeueOutputBuffer(info, 20_000);
            } catch (Exception e) {
                if (decoder == codec && !closed) Log.e(TAG, "取解碼輸出失敗：" + e, e);
                return; // 解碼器已釋放（換格式或結束）時不算錯誤
            }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                try {
                    Log.i(TAG, "解碼輸出格式：" + codec.getOutputFormat());
                } catch (Exception ignored) {
                }
            } else if (index >= 0) {
                boolean render = syncToAudio(info.presentationTimeUs, codec);
                try {
                    codec.releaseOutputBuffer(index, render);
                } catch (Exception e) {
                    if (decoder == codec && !closed) Log.e(TAG, "顯示解碼輸出失敗：" + e, e);
                    return;
                }
                lastOutputMs = System.currentTimeMillis();
                if (!render) {
                    if (decoder != codec) return;
                    continue; // 過期的格：解了但不顯示
                }
                statFramesOut.incrementAndGet();
                if (!firstFrameShown) {
                    firstFrameShown = true;
                    Listener l = listener;
                    if (l != null) l.onFirstFrame();
                }
            }
            if (decoder != codec) return; // 已換成新的解碼器（不鎖，避免與送入影格互等）
        }
    }
}
