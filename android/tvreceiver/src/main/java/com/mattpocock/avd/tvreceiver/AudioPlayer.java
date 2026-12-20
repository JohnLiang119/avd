package com.mattpocock.avd.tvreceiver;

import android.annotation.TargetApi;
import android.media.AudioAttributes;
import android.media.AudioFormat;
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
 * 自己一條執行緒；佇列超過上限（約 0.25 秒）就清空，延遲不累積。需要 Android 6（AudioTrack.Builder）。
 */
@TargetApi(Build.VERSION_CODES.M)
final class AudioPlayer {

    private static final String TAG = ReceiverService.TAG;
    private static final int MAX_PENDING = 12;

    private final MediaCodec codec;
    private final AudioTrack track;
    private final LinkedBlockingQueue<CamStream.AudioPacket> pending = new LinkedBlockingQueue<>();
    private volatile boolean released;
    private final AtomicInteger statIn = new AtomicInteger();
    private final AtomicInteger statDropped = new AtomicInteger();

    AudioPlayer(CamStream.AudioConfig config) throws Exception {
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
                        track.write(pcm, 0, info.size); // 阻塞直到寫入，AudioTrack 本身控制播放速度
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
