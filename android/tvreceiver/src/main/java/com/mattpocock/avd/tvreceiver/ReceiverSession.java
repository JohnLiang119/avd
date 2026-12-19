package com.mattpocock.avd.tvreceiver;

import android.media.MediaCodec;
import android.media.MediaFormat;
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

    private final Socket socket;
    private final Object codecLock = new Object();
    private volatile Listener listener;
    private volatile boolean closed;

    private Surface surface;
    private volatile MediaCodec decoder;
    private int decoderWidth;
    private int decoderHeight;
    private byte[] config;
    private Format format;
    private boolean recording;
    private boolean waitKeyFrame = true;
    private volatile boolean firstFrameShown;

    ReceiverSession(Socket socket) {
        this.socket = socket;
    }

    void start() {
        new Thread(this::readLoop, "avd-receiver-read").start();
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
        synchronized (codecLock) {
            releaseDecoderLocked();
        }
        ReceiverService.clearIf(this);
        Log.i(TAG, "連線結束：" + reason);
        Listener l = listener;
        if (l != null) l.onEnded(reason);
    }

    private void readLoop() {
        String reason = "手機已斷線";
        try {
            InputStream raw = socket.getInputStream();
            DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(raw, 256 * 1024));
            while (!closed) {
                CamStream.Message m = CamStream.readMessage(in);
                switch (m.type) {
                    case CamStream.TYPE_FORMAT:
                        onFormat(new JSONObject(new String(m.payload, StandardCharsets.UTF_8)));
                        break;
                    case CamStream.TYPE_CONFIG:
                        synchronized (codecLock) {
                            config = m.payload;
                            rebuildDecoderLocked();
                        }
                        break;
                    case CamStream.TYPE_FRAME:
                        queueFrame(CamStream.decodeFrame(m.payload));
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
                    case CamStream.TYPE_BYE:
                        reason = "手機已結束";
                        return;
                    default:
                        // PING 與未知型別：略過（未知型別留給之後的版本擴充）
                        break;
                }
            }
        } catch (Exception e) {
            if (!closed) Log.w(TAG, "讀取中斷", e);
        } finally {
            close(reason);
        }
    }

    private void onFormat(JSONObject o) {
        Format f = new Format(o.optInt("width"), o.optInt("height"),
                CamStream.normalizeRotation(o.optInt("rotation")), o.optBoolean("mirror", false));
        synchronized (codecLock) {
            format = f;
            if (decoder != null && (decoderWidth != f.width || decoderHeight != f.height)) rebuildDecoderLocked();
        }
        Listener l = listener;
        if (l != null) l.onFormat(f);
    }

    private void queueFrame(CamStream.Frame frame) {
        synchronized (codecLock) {
            MediaCodec codec = decoder;
            if (codec == null) return;
            if (waitKeyFrame && !frame.keyFrame) return;
            try {
                int index = codec.dequeueInputBuffer(50_000);
                if (index < 0) {
                    // 解碼器忙不過來：丟掉這格，等下一個關鍵影格，避免畫面破碎
                    waitKeyFrame = true;
                    return;
                }
                ByteBuffer buf = codec.getInputBuffer(index);
                if (buf == null || buf.capacity() < frame.data.length) {
                    codec.queueInputBuffer(index, 0, 0, frame.ptsUs, 0);
                    waitKeyFrame = true;
                    return;
                }
                buf.clear();
                buf.put(frame.data);
                codec.queueInputBuffer(index, 0, frame.data.length, frame.ptsUs, 0);
                waitKeyFrame = false;
            } catch (Exception e) {
                Log.w(TAG, "送入解碼器失敗，重建解碼器", e);
                rebuildDecoderLocked();
            }
        }
    }

    /** 釋放舊解碼器，條件齊全時建立新的（電視只能同時開一個硬體解碼器）。 */
    private void rebuildDecoderLocked() {
        releaseDecoderLocked();
        if (closed || surface == null || !surface.isValid() || config == null || format == null) return;
        if (format.width <= 0 || format.height <= 0) return;
        MediaCodec codec = null;
        try {
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            MediaFormat mf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, format.width, format.height);
            mf.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Math.max(1 << 20, format.width * format.height));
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
            waitKeyFrame = true;
            final MediaCodec drainCodec = codec;
            new Thread(() -> drainLoop(drainCodec), "avd-receiver-drain").start();
            Log.i(TAG, "解碼器：" + codec.getName() + " " + format.width + "x" + format.height);
        } catch (Exception e) {
            Log.e(TAG, "無法建立解碼器", e);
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
        } catch (Exception ignored) {
        }
        try {
            codec.release();
        } catch (Exception ignored) {
        }
    }

    /** 一有輸出就立刻顯示（不依時間戳等待），延遲最短。 */
    private void drainLoop(MediaCodec codec) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!closed) {
            int index;
            try {
                index = codec.dequeueOutputBuffer(info, 20_000);
            } catch (Exception e) {
                return; // 解碼器已釋放
            }
            if (index >= 0) {
                try {
                    codec.releaseOutputBuffer(index, true);
                } catch (Exception e) {
                    return;
                }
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
