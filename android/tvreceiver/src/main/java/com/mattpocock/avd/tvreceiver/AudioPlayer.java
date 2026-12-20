package com.mattpocock.avd.tvreceiver;

import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.util.Log;

import com.mattpocock.avd.camstream.CamStream;

import java.nio.ByteBuffer;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 投螢幕的聲音（OpenSpec screen-mirror-audio D4）：AAC 解碼後寫入 AudioTrack，收到就播、不依時間戳等待。
 *
 * 同時是影音同步的主時鐘（screen-mirror-av-sync D3）：{@link #clockUs()} 回傳現在聽到的聲音是手機哪個時間點的。
 *
 * 自己一條執行緒；佇列超過上限（約 0.25 秒）就清空，延遲不累積。需要 Android 6（AudioTrack.Builder）。
 */
@TargetApi(Build.VERSION_CODES.M)
final class AudioPlayer {

    private static final String TAG = ReceiverService.TAG;
    private static final int MAX_PENDING = 12;
    /** 寫入紀錄筆數（每筆約 21 ms，共約 1.3 秒，遠大於 AudioTrack 緩衝）。 */
    private static final int SEGMENTS = 64;
    /** 超過這麼久沒有新聲音寫入，聲音時鐘視為無效（手機暫停或沒聲音）。 */
    private static final long STALE_NS = 300_000_000L;

    private final MediaCodec codec;
    private final AudioTrack track;
    private final LinkedBlockingQueue<CamStream.AudioPacket> pending = new LinkedBlockingQueue<>();
    private volatile boolean released;
    private final AtomicInteger statIn = new AtomicInteger();
    private final AtomicInteger statDropped = new AtomicInteger();

    private final int sampleRate;
    private final int bytesPerFrame;
    private final Object clockLock = new Object();
    private final long[] segFrames = new long[SEGMENTS];
    private final long[] segPts = new long[SEGMENTS];
    private int segStart;
    private int segCount;
    private long framesWritten;
    private volatile long lastWriteNs;
    private final AudioTimestamp audioTs = new AudioTimestamp();

    AudioPlayer(CamStream.AudioConfig config) throws Exception {
        sampleRate = config.sampleRate;
        bytesPerFrame = config.channels * 2;
        int channelMask = config.channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int min = AudioTrack.getMinBufferSize(config.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT);
        int frameBytes = 1024 * config.channels * 2;
        AudioTrack.Builder tb = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(config.sampleRate)
                        .setChannelMask(channelMask)
                        .build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(min, frameBytes * 4));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            tb.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
        }
        AudioTrack t = tb.build();
        MediaCodec c = null;
        try {
            c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            MediaFormat mf = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, config.sampleRate, config.channels);
            mf.setInteger(MediaFormat.KEY_IS_ADTS, 0);
            mf.setByteBuffer("csd-0", ByteBuffer.wrap(config.csd));
            c.configure(mf, null, null, 0);
            c.start();
        } catch (Exception e) {
            t.release();
            if (c != null) c.release();
            throw e;
        }
        codec = c;
        track = t;
        track.play();
        new Thread(this::loop, "avd-receiver-audio").start();
        Log.i(TAG, "聲音：" + codec.getName() + " " + config.sampleRate + " Hz " + config.channels
                + " 聲道，AudioTrack 緩衝 " + track.getBufferSizeInFrames() + " 格");
    }

    void offer(CamStream.AudioPacket packet) {
        if (released) return;
        statIn.incrementAndGet();
        if (pending.size() >= MAX_PENDING) {
            int n = pending.size();
            pending.clear();
            statDropped.addAndGet(n);
            Log.w(TAG, "聲音跟不上，丟掉 " + n + " 個封包");
        }
        pending.offer(packet);
    }

    /** 每秒統計一行；回傳 null 表示這一秒沒有聲音。 */
    String takeStats() {
        int in = statIn.getAndSet(0);
        int drop = statDropped.getAndSet(0);
        if (in == 0 && drop == 0) return null;
        return "音訊 in=" + in + " drop=" + drop;
    }

    // ---- 聲音時鐘（screen-mirror-av-sync D3）----

    /** 這一批 PCM 從 AudioTrack 第幾格開始、是手機哪個時間點的。 */
    private void recordSegment(long ptsUs) {
        synchronized (clockLock) {
            int i = (segStart + segCount) % SEGMENTS;
            segFrames[i] = framesWritten;
            segPts[i] = ptsUs;
            if (segCount < SEGMENTS) segCount++;
            else segStart = (segStart + 1) % SEGMENTS;
        }
    }

    /** AudioTrack 現在正在播第幾格（含輸出延遲的估計）；取不到回傳 -1。呼叫端持有 clockLock。 */
    private long playFrameLocked() {
        long frame;
        try {
            if (track.getTimestamp(audioTs)) {
                frame = audioTs.framePosition + (System.nanoTime() - audioTs.nanoTime) * sampleRate / 1_000_000_000L;
            } else {
                frame = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
            }
        } catch (Exception e) {
            return -1;
        }
        return Math.max(0, Math.min(frame, framesWritten)); // 斷音時不會超過已寫入的
    }

    /** 現在聽到的聲音對應的手機時間（微秒）；沒有聲音、已結束或太久沒有新聲音時回傳 -1。 */
    long clockUs() {
        if (released || segCount == 0 || System.nanoTime() - lastWriteNs > STALE_NS) return -1;
        synchronized (clockLock) {
            long frame = playFrameLocked();
            if (frame < 0) return -1;
            return AvSync.ptsAt(segFrames, segPts, segStart, segCount, frame, sampleRate);
        }
    }

    /** 還沒播出的聲音（AudioTrack 內＋待解碼的封包），毫秒。 */
    long bufferedMs() {
        long inTrack;
        synchronized (clockLock) {
            long frame = playFrameLocked();
            inTrack = frame < 0 ? 0 : framesWritten - frame;
        }
        return (inTrack + pending.size() * 1024L) * 1000 / sampleRate;
    }

    void release() {
        if (released) return;
        released = true;
        pending.clear();
    }

    private void loop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] pcm = new byte[0];
        try {
            while (!released) {
                CamStream.AudioPacket p = pending.poll(100, TimeUnit.MILLISECONDS);
                if (p != null) {
                    int in = codec.dequeueInputBuffer(20_000);
                    if (in >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(in);
                        if (buf != null && buf.capacity() >= p.data.length) {
                            buf.clear();
                            buf.put(p.data);
                            codec.queueInputBuffer(in, 0, p.data.length, p.ptsUs, 0);
                        } else {
                            codec.queueInputBuffer(in, 0, 0, p.ptsUs, 0);
                            statDropped.incrementAndGet();
                        }
                    } else {
                        statDropped.incrementAndGet();
                    }
                }
                while (!released) {
                    int out = codec.dequeueOutputBuffer(info, 0);
                    if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        Log.i(TAG, "聲音解碼輸出格式：" + codec.getOutputFormat());
                        continue;
                    }
                    if (out < 0) break;
                    ByteBuffer o = codec.getOutputBuffer(out);
                    if (o != null && info.size > 0) {
                        if (pcm.length < info.size) pcm = new byte[info.size];
                        o.position(info.offset);
                        o.get(pcm, 0, info.size);
                        recordSegment(info.presentationTimeUs);
                        int written = track.write(pcm, 0, info.size); // 阻塞直到寫入，AudioTrack 本身控制播放速度
                        if (written > 0) {
                            synchronized (clockLock) {
                                framesWritten += written / bytesPerFrame;
                            }
                            lastWriteNs = System.nanoTime();
                        }
                    }
                    codec.releaseOutputBuffer(out, false);
                }
            }
        } catch (Exception e) {
            if (!released) Log.e(TAG, "聲音播放中斷：" + e, e);
        } finally {
            released = true;
            try {
                codec.stop();
            } catch (Exception ignored) {
            }
            codec.release();
            try {
                track.stop();
            } catch (Exception ignored) {
            }
            track.release();
        }
    }
}
