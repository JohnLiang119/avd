package com.mattpocock.avd;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * 內部音訊（手機播放的聲音）擷取（OpenSpec android-screen-record D15）。
 *
 * 用 {@link AudioPlaybackCaptureConfiguration}（API 29+，需要 MediaProjection 與 RECORD_AUDIO）擷取播放中的聲音，
 * 經 AAC 編碼寫成暫存的 .m4a；錄影結束後由 {@link Mp4Mux} 與影片合併。
 * 另可在錄製期間把媒體音量調成 0（「錄製時靜音」），結束時還原；原音量存在 SharedPreferences，
 * 即使程序被殺也能在下次啟動時還原。
 */
@RequiresApi(Build.VERSION_CODES.Q)
final class InternalAudio {

    private static final String TAG = "InternalAudio";
    static final int SAMPLE_RATE = 44_100;
    private static final int CHANNELS = 2;
    private static final int BYTES_PER_FRAME = CHANNELS * 2;

    private static final String PREFS = "avd_record_mute";
    private static final String KEY_PREV_VOLUME = "prevMusicVolume";

    private final Context context;
    private final AudioRecord record;
    private final MediaCodec codec;
    private final MediaMuxer muxer;
    private final File file;
    private final boolean muted;

    private int track = -1;
    private boolean muxerStarted;
    private Thread thread;
    private volatile boolean running;
    private boolean stopped;
    private boolean released;
    private boolean handedOff;
    /** 開始擷取的時間（elapsedRealtime 奈秒），用來與影片對時。 */
    volatile long startNs;
    /** 擷取到的最大振幅（0–32767），診斷用：全程 0 代表沒錄到聲音。 */
    volatile int peak;

    private InternalAudio(Context context, AudioRecord record, MediaCodec codec, MediaMuxer muxer, File file, boolean muted) {
        this.context = context;
        this.record = record;
        this.codec = codec;
        this.muxer = muxer;
        this.file = file;
        this.muted = muted;
    }

    /**
     * 開始擷取。ownUidOnly＝只擷取本 App 的播放（網頁錄影用，不錄到別的 App 的聲音）；false＝擷取整支手機的媒體聲音（螢幕錄影）。
     * 任何一步失敗都會丟例外，且已清掉自己建立的資源。
     */
    static InternalAudio start(Context context, MediaProjection projection, boolean ownUidOnly, boolean mute) throws Exception {
        AudioPlaybackCaptureConfiguration.Builder cb = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN);
        if (ownUidOnly) cb.addMatchingUid(Process.myUid());
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord ar = new AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(cb.build())
                .setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(minBuf, 16384) * 2)
                .build();
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        File f = null;
        try {
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("無法初始化內部音訊擷取");
            MediaFormat mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS);
            mf.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            mf.setInteger(MediaFormat.KEY_BIT_RATE, ScreenRecordProfile.AUDIO_BIT_RATE);
            mf.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(mf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            f = File.createTempFile("avdaudio", ".m4a", context.getCacheDir());
            muxer = new MediaMuxer(f.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            codec.start();
            InternalAudio ia = new InternalAudio(context, ar, codec, muxer, f, mute);
            if (mute) ia.applyMute();
            ia.begin();
            return ia;
        } catch (Exception e) {
            try { ar.release(); } catch (Exception ignored) { /* 已盡力 */ }
            try { if (codec != null) codec.release(); } catch (Exception ignored) { /* 已盡力 */ }
            try { if (muxer != null) muxer.release(); } catch (Exception ignored) { /* 已盡力 */ }
            if (f != null) f.delete();
            restoreMute(context);
            throw e;
        }
    }

    private void begin() {
        record.startRecording();
        startNs = SystemClock.elapsedRealtimeNanos();
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                pump();
            }
        }, "AvdInternalAudio");
        thread.start();
    }

    private void pump() {
        byte[] buf = new byte[8192];
        long frames = 0;
        try {
            while (running) {
                int n = record.read(buf, 0, buf.length);
                if (n < 0) break;
                if (n == 0) continue;
                n -= n % BYTES_PER_FRAME;
                trackPeak(buf, n);
                feed(buf, n, frames);
                frames += n / BYTES_PER_FRAME;
                drain(false);
            }
            // 結尾：送出 EOS 並排空編碼器
            int idx;
            do {
                idx = codec.dequeueInputBuffer(10_000);
            } while (idx < 0 && drainAndContinue());
            if (idx >= 0) {
                codec.queueInputBuffer(idx, 0, 0, frames * 1_000_000L / SAMPLE_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            }
            drain(true);
        } catch (Exception e) {
            Log.e(TAG, "內部音訊編碼失敗", e);
        }
    }

    private boolean drainAndContinue() {
        drain(false);
        return true;
    }

    private void trackPeak(byte[] buf, int n) {
        int p = peak;
        for (int i = 0; i + 1 < n; i += 2) {
            int v = (short) ((buf[i] & 0xff) | (buf[i + 1] << 8));
            if (v < 0) v = -v;
            if (v > p) p = v;
        }
        peak = p;
    }

    private void feed(byte[] buf, int n, long frameBase) {
        int off = 0;
        while (off < n) {
            int idx = codec.dequeueInputBuffer(10_000);
            if (idx < 0) {
                drain(false);
                continue;
            }
            ByteBuffer in = codec.getInputBuffer(idx);
            in.clear();
            int len = Math.min(in.capacity(), n - off);
            len -= len % BYTES_PER_FRAME;
            if (len <= 0) {
                codec.queueInputBuffer(idx, 0, 0, 0, 0);
                break;
            }
            in.put(buf, off, len);
            long pts = (frameBase + off / BYTES_PER_FRAME) * 1_000_000L / SAMPLE_RATE;
            codec.queueInputBuffer(idx, 0, len, pts, 0);
            off += len;
        }
    }

    private void drain(boolean untilEos) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int idle = 0;
        while (true) {
            int idx = codec.dequeueOutputBuffer(info, untilEos ? 10_000 : 0);
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!untilEos || ++idle > 200) return;
                continue;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxerStarted) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                }
                continue;
            }
            if (idx < 0) continue;
            ByteBuffer out = codec.getOutputBuffer(idx);
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
            if (info.size > 0 && muxerStarted && out != null) {
                out.position(info.offset);
                out.limit(info.offset + info.size);
                muxer.writeSampleData(track, out, info);
            }
            codec.releaseOutputBuffer(idx, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        }
    }

    /** 停止擷取並收尾暫存檔；沒有錄到任何資料時回傳 null。可重複呼叫。 */
    synchronized File stop() {
        if (stopped) return muxerStarted ? file : null;
        stopped = true;
        running = false;
        try {
            if (thread != null) thread.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try { record.stop(); } catch (Exception e) { Log.w(TAG, "AudioRecord.stop 失敗", e); }
        try { codec.stop(); } catch (Exception e) { Log.w(TAG, "codec.stop 失敗", e); }
        try { if (muxerStarted) muxer.stop(); } catch (Exception e) {
            Log.w(TAG, "muxer.stop 失敗", e);
            muxerStarted = false;
        }
        Log.i(TAG, "內部音訊峰值 " + peak + (muted ? "（錄製時靜音）" : ""));
        return muxerStarted ? file : null;
    }

    /** 停止並把暫存音訊檔交給 {@link RecordOutput}（之後由它負責合併與刪除）。沒有資料時回傳 null。 */
    synchronized File handOff() {
        File f = stop();
        if (f != null) handedOff = true;
        return f;
    }

    /** 釋放資源並還原音量；音訊檔若沒交出去就刪掉。可重複呼叫。 */
    synchronized void release() {
        if (released) return;
        stop();
        released = true;
        if (!handedOff) deleteFile();
        try { record.release(); } catch (Exception ignored) { /* 已盡力 */ }
        try { codec.release(); } catch (Exception ignored) { /* 已盡力 */ }
        try { muxer.release(); } catch (Exception ignored) { /* 已盡力 */ }
        restoreMute(context);
    }

    /** 合併完成或放棄時刪掉暫存音訊檔。 */
    void deleteFile() {
        if (file != null && file.exists() && !file.delete()) Log.w(TAG, "無法刪除暫存音訊檔");
    }

    // ---- 錄製時靜音 ----

    private void applyMute() {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        // 已有未還原的記錄（上次異常結束）就保留它，才不會把 0 當成原音量
        if (!sp.contains(KEY_PREV_VOLUME)) {
            sp.edit().putInt(KEY_PREV_VOLUME, am.getStreamVolume(AudioManager.STREAM_MUSIC)).apply();
        }
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0);
        } catch (Exception e) {
            Log.w(TAG, "無法把媒體音量調為 0", e);
        }
    }

    /** 還原錄影前的媒體音量；沒有待還原的記錄就什麼都不做。 */
    static void restoreMute(Context context) {
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!sp.contains(KEY_PREV_VOLUME)) return;
            int prev = sp.getInt(KEY_PREV_VOLUME, -1);
            sp.edit().remove(KEY_PREV_VOLUME).apply();
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && prev >= 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, prev, 0);
        } catch (Exception e) {
            Log.w(TAG, "無法還原媒體音量", e);
        }
    }
}
