package com.mattpocock.avd;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 投螢幕的聲音（OpenSpec screen-mirror-audio D2）：擷取手機正在播放的聲音，編成 AAC-LC 交給 {@link Sink}。
 *
 * 單一執行緒：讀 PCM → 送編碼器 → 取輸出。需要 Android 10 與錄音權限；建構失敗時丟出例外，呼叫端照常只投畫面。
 */
@RequiresApi(29)
final class ScreenAudioCapture {

    private static final String TAG = "ScreenAudio";
    static final int SAMPLE_RATE = 48000;
    static final int CHANNELS = 2;
    private static final int BIT_RATE = 128_000;
    /** 每次讀取 1024 個取樣（一個 AAC 封包，約 21 毫秒）。 */
    private static final int CHUNK_BYTES = 1024 * CHANNELS * 2;

    interface Sink {
        void onAudioConfig(int sampleRate, int channels, byte[] csd, int offset, int length);

        void onAudio(long ptsUs, byte[] data, int offset, int length);
    }

    private final AudioRecord record;
    private final MediaCodec codec;
    private final Sink sink;
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private Thread thread;

    @SuppressLint("MissingPermission") // 呼叫端已確認錄音權限
    ScreenAudioCapture(MediaProjection projection, Sink sink) throws Exception {
        this.sink = sink;
        AudioPlaybackCaptureConfiguration capture = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build();
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord r = new AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(min, 0) + CHUNK_BYTES * 4)
                .setAudioPlaybackCaptureConfig(capture)
                .build();
        if (r.getState() != AudioRecord.STATE_INITIALIZED) {
            r.release();
            throw new IllegalStateException("無法開啟聲音擷取");
        }
        MediaCodec c = null;
        try {
            c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            MediaFormat mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS);
            mf.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            mf.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
            mf.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES * 2);
            c.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (Exception e) {
            r.release();
            if (c != null) c.release();
            throw e;
        }
        record = r;
        codec = c;
    }

    void start() {
        codec.start();
        record.startRecording();
        thread = new Thread(this::loop, "avd-screen-audio");
        thread.start();
        Log.i(TAG, "開始擷取聲音 " + SAMPLE_RATE + " Hz " + CHANNELS + " 聲道 " + BIT_RATE + " bps");
    }

    void stop() {
        if (!stopped.compareAndSet(false, true)) return;
        try {
            record.stop(); // 讓卡在 read 的執行緒返回
        } catch (Exception ignored) {
        }
        Thread t = thread;
        if (t != null) {
            try {
                t.join(500);
            } catch (InterruptedException ignored) {
            }
        }
        record.release();
        try {
            codec.stop();
        } catch (Exception ignored) {
        }
        codec.release();
        Log.i(TAG, "停止擷取聲音");
    }

    /**
     * 第 frame 個取樣的擷取時間（微秒，System.nanoTime 同一個單調時鐘；screen-mirror-av-sync D2），
     * 與影像的時間戳可以直接比較。取不到 AudioRecord 的時間時，退回「開始時間＋已讀取樣數」。
     */
    private long captureTimeUs(AudioTimestamp ts, long frame, long startUs) {
        try {
            if (record.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && ts.nanoTime > 0) {
                return (ts.nanoTime + (frame - ts.framePosition) * 1_000_000_000L / SAMPLE_RATE) / 1000;
            }
        } catch (Exception ignored) {
        }
        return startUs + frame * 1_000_000L / SAMPLE_RATE;
    }

    private void loop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] out = new byte[0];
        long startUs = System.nanoTime() / 1000;
        long frames = 0; // 已讀取的取樣數（每聲道）
        AudioTimestamp ts = new AudioTimestamp();
        int bytesPerFrame = CHANNELS * 2;
        try {
            while (!stopped.get()) {
                int in = codec.dequeueInputBuffer(10_000);
                if (in >= 0) {
                    ByteBuffer buf = codec.getInputBuffer(in);
                    int n = 0;
                    if (buf != null) {
                        buf.clear();
                        n = record.read(buf, Math.min(CHUNK_BYTES, buf.capacity()), AudioRecord.READ_BLOCKING);
                    }
                    if (n < 0) {
                        Log.e(TAG, "讀取聲音失敗：" + n);
                        codec.queueInputBuffer(in, 0, 0, 0, 0);
                        return;
                    }
                    long ptsUs = captureTimeUs(ts, frames, startUs);
                    frames += n / bytesPerFrame;
                    codec.queueInputBuffer(in, 0, n, ptsUs, 0);
                }
                // 取出所有已完成的封包
                while (!stopped.get()) {
                    int index = codec.dequeueOutputBuffer(info, 0);
                    if (index < 0) break;
                    ByteBuffer o = codec.getOutputBuffer(index);
                    if (o != null && info.size > 0) {
                        if (out.length < info.size) out = new byte[info.size];
                        o.position(info.offset);
                        o.get(out, 0, info.size);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            sink.onAudioConfig(SAMPLE_RATE, CHANNELS, out, 0, info.size);
                        } else {
                            sink.onAudio(info.presentationTimeUs, out, 0, info.size);
                        }
                    }
                    codec.releaseOutputBuffer(index, false);
                }
            }
        } catch (Exception e) {
            if (!stopped.get()) Log.e(TAG, "聲音擷取中斷", e);
        }
    }
}
