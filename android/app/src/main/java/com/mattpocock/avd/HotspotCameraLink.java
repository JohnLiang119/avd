package com.mattpocock.avd;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Size;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.camera.core.Preview;
import androidx.camera.core.SurfaceRequest;
import androidx.core.content.ContextCompat;

import com.mattpocock.avd.camstream.CamStream;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 即時鏡頭經熱點傳到電視上的「AVD 鏡頭接收」（OpenSpec live-camera-hotspot）。
 *
 * <ul>
 *   <li>尋找接收端（design.md D5）：先試上次投放影片的電視，再掃描本機各網路介面的 /24 網段；未連上時每 3 秒重試。</li>
 *   <li>編碼（D3）：CameraX Preview 的畫面直接送進 MediaCodec 的輸入 Surface，H.264 Baseline、每秒一個關鍵影格。</li>
 *   <li>送出（D3）：單一寫入執行緒；佇列積壓時丟掉舊影格並要求新的關鍵影格，不累積延遲。</li>
 * </ul>
 *
 * 所有 {@link Listener} 回呼都在主執行緒。
 */
final class HotspotCameraLink {

    private static final String TAG = "HotspotCamera";
    private static final int CONNECT_TIMEOUT_MS = 400;
    private static final int HELLO_TIMEOUT_MS = 1500;
    private static final int RETRY_MS = 3000;
    private static final int PING_MS = 1000;
    private static final int MAX_QUEUED_FRAMES = 15; // 約 0.5 秒
    private static final long MAX_QUEUED_BYTES = 2L * 1024 * 1024;
    /** 聲音封包上限（約 0.5 秒，screen-mirror-audio D3）。 */
    private static final int MAX_QUEUED_AUDIO = 25;

    interface Listener {
        void onLinkConnected(String name, int width, int height);

        /** 已連上的電視端中斷（電視按返回、關機或網路斷線）；手機自己 stop() 不會呼叫。 */
        void onLinkDisconnected(String reason);

        /** 鏡頭交給編碼器的實際尺寸（live-camera-4k D2：與要求的比較，判斷是否退回）。 */
        void onStreamSize(int width, int height);

        /** 這個尺寸的編碼器開不起來（live-camera-4k D2：4K 時退回 1080p）。 */
        void onEncoderFailed(int width, int height);

        /** 最近一秒實際送出的影格數（狀態列「@幀率」）。 */
        void onSendRate(int fps);
    }

    /** 佇列中的一則訊息。 */
    private static final class Out {
        final int type;
        final byte[] payload;
        final boolean keyFrame;

        Out(int type, byte[] payload, boolean keyFrame) {
            this.type = type;
            this.payload = payload;
            this.keyFrame = keyFrame;
        }
    }

    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final android.content.Context context;

    private volatile String hintHost;
    private volatile boolean running;
    private volatile Socket socket;
    private volatile boolean connected;
    private volatile String tvName = "";
    private volatile int tvWidth;
    private volatile int tvHeight;
    /** 接收端硬體解碼器可解的最大尺寸（live-camera-4k），例如「3840x2160」；舊版接收端為空。 */
    private volatile String tvMaxDecode = "";
    /** 接收端的協定版本；2 起影格帶送出時間。 */
    private volatile int tvProto = 1;
    /** 接收端能播聲音（proto 3 交握的 audio）。 */
    private volatile boolean tvAudio;
    private Thread discoveryThread;

    /** 每次連線一個新的佇列，舊連線收尾時不會搶到新連線的訊息。 */
    private volatile LinkedBlockingDeque<Out> queue = new LinkedBlockingDeque<>();
    private long queuedBytes;
    private int queuedFrames;
    private int queuedAudio;
    private boolean needKeyFrame;
    private final Object queueLock = new Object();

    private volatile boolean mirror;
    private volatile boolean recording;
    private volatile int rotationDegrees;
    private volatile Size encodeSize;
    private volatile byte[] codecConfig;
    private volatile Encoder encoder;

    HotspotCameraLink(android.content.Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void setHintHost(String host) {
        hintHost = host == null || host.trim().isEmpty() ? null : host.trim();
    }

    boolean isConnected() {
        return connected;
    }

    String tvName() {
        return tvName;
    }

    int tvWidth() {
        return tvWidth;
    }

    int tvHeight() {
        return tvHeight;
    }

    String tvMaxDecode() {
        return tvMaxDecode;
    }

    /** 已連上、且接收端能播聲音。 */
    boolean tvSupportsAudio() {
        return connected && tvAudio;
    }

    /** 已連上、且接收端回報能解 3840x2160。 */
    boolean tvSupports4k() {
        return connected && CamStream.fits(tvMaxDecode, 3840, 2160);
    }

    /** 編碼器目前的實際尺寸；還沒有時為 null。 */
    Size encodeSize() {
        return encodeSize;
    }

    /** 開始尋找接收端（已在找或已連上時不重複）。 */
    synchronized void start() {
        if (running) return;
        running = true;
        discoveryThread = new Thread(this::discoveryLoop, "avd-hotspot-discovery");
        discoveryThread.start();
    }

    /** 結束：通知電視（BYE）並關閉連線，電視會收起畫面。 */
    synchronized void stop() {
        running = false;
        if (discoveryThread != null) discoveryThread.interrupt();
        discoveryThread = null;
        Socket s = socket;
        if (s != null && connected) {
            // 盡量讓 BYE 送出去，再關閉
            enqueue(new Out(CamStream.TYPE_BYE, new byte[0], false));
            new Thread(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException ignored) {
                }
                closeSocket(s);
            }, "avd-hotspot-close").start();
        } else {
            closeSocket(s);
        }
        connected = false;
        socket = null;
    }

    void setMirror(boolean value) {
        mirror = value;
        sendFormat();
    }

    void setRecording(boolean value) {
        if (recording == value) return;
        recording = value;
        sendState();
    }

    // ---- 尋找與連線 ----

    private void discoveryLoop() {
        while (running) {
            if (!connected) {
                Probe found = findReceiver();
                if (found != null && running) {
                    onConnected(found);
                } else if (found != null) {
                    closeSocket(found.socket);
                }
            }
            try {
                Thread.sleep(RETRY_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static final class Probe {
        final Socket socket;
        final JSONObject hello;

        Probe(Socket socket, JSONObject hello) {
            this.socket = socket;
            this.hello = hello;
        }
    }

    private Probe findReceiver() {
        String hint = hintHost;
        if (hint != null) {
            Probe p = probe(hint);
            if (p != null) return p;
        }
        List<String> candidates = new ArrayList<>();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        if (hint != null) seen.add(hint);
        for (String own : localLanAddresses()) {
            for (String c : CamStream.subnetCandidates(own)) {
                if (seen.add(c)) candidates.add(c);
            }
        }
        if (candidates.isEmpty()) return null;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        ExecutorCompletionService<Probe> ecs = new ExecutorCompletionService<>(pool);
        final AtomicBoolean done = new AtomicBoolean(false);
        List<Future<Probe>> futures = new ArrayList<>();
        for (final String host : candidates) {
            futures.add(ecs.submit(() -> done.get() || !running ? null : probe(host)));
        }
        Probe winner = null;
        try {
            for (int i = 0; i < futures.size(); i++) {
                Probe p = ecs.take().get();
                if (p == null) continue;
                if (winner == null) {
                    winner = p;
                    done.set(true);
                } else {
                    closeSocket(p.socket);
                }
            }
        } catch (Exception e) {
            // 被中斷（離開畫面）：收掉已找到的
            if (winner != null) closeSocket(winner.socket);
            winner = null;
        } finally {
            pool.shutdownNow();
        }
        return winner;
    }

    /** 連線並交握；不是接收端就回傳 null。 */
    private Probe probe(String host) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, CamStream.PORT), CONNECT_TIMEOUT_MS);
            s.setTcpNoDelay(true);
            s.setSoTimeout(HELLO_TIMEOUT_MS);
            CamStream.writeMagic(s.getOutputStream());
            JSONObject hello = new JSONObject(CamStream.readHello(s.getInputStream()));
            if (!"avd-tv-receiver".equals(hello.optString("app"))) {
                closeSocket(s);
                return null;
            }
            s.setSoTimeout(0);
            return new Probe(s, hello);
        } catch (Exception e) {
            closeSocket(s);
            return null;
        }
    }

    /** 本機的區網 IPv4（略過行動網路、VPN 等介面，只取 /16～/30 的網段）。 */
    private static List<String> localLanAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                try {
                    if (!ni.isUp() || ni.isLoopback()) continue;
                } catch (Exception e) {
                    continue;
                }
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("pdp")
                        || name.startsWith("tun") || name.startsWith("dummy") || name.startsWith("clat")
                        || name.startsWith("v4-")) {
                    continue;
                }
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    int prefix = ia.getNetworkPrefixLength();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress() && prefix >= 16 && prefix <= 30) {
                        out.add(a.getHostAddress());
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "列舉網路介面失敗", e);
        }
        return out;
    }

    private void onConnected(Probe p) {
        socket = p.socket;
        tvName = p.hello.optString("name", "");
        tvWidth = p.hello.optInt("width");
        tvHeight = p.hello.optInt("height");
        tvMaxDecode = p.hello.optString("maxDecode", "");
        tvProto = p.hello.optInt("proto", 1);
        tvAudio = p.hello.optBoolean("audio", false);
        final LinkedBlockingDeque<Out> q = new LinkedBlockingDeque<>();
        synchronized (queueLock) {
            queue = q;
            queuedBytes = 0;
            queuedFrames = 0;
            queuedAudio = 0;
            needKeyFrame = true; // 電視要從關鍵影格開始解
        }
        connected = true;
        sendFormat();
        byte[] config = codecConfig;
        if (config != null) enqueue(new Out(CamStream.TYPE_CONFIG, config, false));
        requestKeyFrame();
        Log.i(TAG, "已連上電視接收端：" + tvName + " " + p.socket.getInetAddress()
                + " proto=" + tvProto + " audio=" + tvAudio + " maxDecode=" + tvMaxDecode + " decoder=" + p.hello.optString("decoder"));
        new Thread(() -> writerLoop(p.socket, q), "avd-hotspot-writer").start();
        new Thread(() -> watchLoop(p.socket), "avd-hotspot-watch").start();
        sendState();
        main.post(() -> listener.onLinkConnected(tvName, tvWidth, tvHeight));
    }

    /** 電視不會再送資料；讀到結尾或錯誤代表電視端關閉了連線。 */
    private void watchLoop(Socket s) {
        try {
            InputStream in = s.getInputStream();
            while (in.read() >= 0) {
                // 忽略
            }
        } catch (IOException ignored) {
        }
        onDisconnected(s, "電視端已離開");
    }

    /** 送到結束為止：送出 BYE（手機結束）或連線關閉。 */
    private void writerLoop(Socket s, LinkedBlockingDeque<Out> q) {
        try {
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 256 * 1024));
            try {
                s.setSendBufferSize(1024 * 1024); // 4K 的關鍵影格可能超過 1 MB
            } catch (Exception ignored) {
            }
            long windowStart = System.currentTimeMillis();
            int sentInWindow = 0;
            int lastRate = -1;
            while (!s.isClosed()) {
                long now = System.currentTimeMillis();
                if (now - windowStart >= 1000) {
                    final int rate = (int) Math.round(sentInWindow * 1000.0 / (now - windowStart));
                    if (rate != lastRate) {
                        lastRate = rate;
                        main.post(() -> listener.onSendRate(rate));
                    }
                    windowStart = now;
                    sentInWindow = 0;
                }
                Out o = q.pollFirst(PING_MS, TimeUnit.MILLISECONDS);
                if (o == null) {
                    CamStream.writeMessage(out, CamStream.TYPE_PING, null);
                    out.flush();
                    continue;
                }
                synchronized (queueLock) {
                    if (queue == q) {
                        queuedBytes -= o.payload.length;
                        if (o.type == CamStream.TYPE_FRAME) queuedFrames--;
                        if (o.type == CamStream.TYPE_AUDIO) queuedAudio--;
                    }
                }
                if (o.type == CamStream.TYPE_FRAME) {
                    CamStream.stampSendTime(o.payload, System.currentTimeMillis()); // 送出當下（live-camera-4k D3）
                    sentInWindow++;
                }
                CamStream.writeMessage(out, o.type, o.payload);
                if (q.isEmpty()) out.flush();
                if (o.type == CamStream.TYPE_BYE) {
                    out.flush();
                    return;
                }
            }
        } catch (Exception e) {
            onDisconnected(s, "連線中斷");
        }
    }

    private void onDisconnected(Socket s, String reason) {
        synchronized (this) {
            if (socket != s || !connected) return;
            connected = false;
            socket = null;
        }
        closeSocket(s);
        Log.i(TAG, "電視接收端中斷：" + reason);
        main.post(() -> listener.onLinkDisconnected(reason));
    }

    private static void closeSocket(Socket s) {
        if (s == null) return;
        try {
            s.close();
        } catch (IOException ignored) {
        }
    }

    // ---- 送出佇列 ----

    private void enqueue(Out o) {
        if (!connected) return;
        synchronized (queueLock) {
            if (o.type == CamStream.TYPE_FRAME) {
                if (needKeyFrame && !o.keyFrame) return;
                if (queuedFrames >= MAX_QUEUED_FRAMES || queuedBytes + o.payload.length > MAX_QUEUED_BYTES) {
                    dropQueuedFramesLocked();
                    if (!o.keyFrame) {
                        needKeyFrame = true;
                        requestKeyFrame();
                        return;
                    }
                }
                if (o.keyFrame) needKeyFrame = false;
                queuedFrames++;
            } else if (o.type == CamStream.TYPE_AUDIO) {
                if (queuedAudio >= MAX_QUEUED_AUDIO) return; // 網路跟不上：丟掉，不累積延遲
                queuedAudio++;
            }
            queuedBytes += o.payload.length;
            queue.offerLast(o);
        }
    }

    /** 丟掉佇列中尚未送出的影格（保留格式、設定等控制訊息）。 */
    private void dropQueuedFramesLocked() {
        Iterator<Out> it = queue.iterator();
        int dropped = 0;
        while (it.hasNext()) {
            Out o = it.next();
            if (o.type == CamStream.TYPE_FRAME) {
                it.remove();
                queuedBytes -= o.payload.length;
                queuedFrames--;
                dropped++;
            } else if (o.type == CamStream.TYPE_AUDIO) {
                it.remove();
                queuedBytes -= o.payload.length;
                queuedAudio--;
            }
        }
        if (dropped > 0) Log.d(TAG, "網路壅塞，丟掉 " + dropped + " 格");
    }

    // ---- 聲音（screen-mirror-audio）----

    /** 聲音格式；每次開始擷取送一次。接收端不支援聲音時不送。 */
    void sendAudioConfig(int sampleRate, int channels, byte[] csd, int offset, int length) {
        if (!tvAudio) return;
        enqueue(new Out(CamStream.TYPE_AUDIO_CONFIG,
                CamStream.encodeAudioConfig(sampleRate, channels, csd, offset, length), false));
    }

    void sendAudio(long ptsUs, byte[] data, int offset, int length) {
        if (!tvAudio) return;
        enqueue(new Out(CamStream.TYPE_AUDIO, CamStream.encodeAudio(ptsUs, data, offset, length), false));
    }

    private void requestKeyFrame() {
        Encoder e = encoder;
        if (e != null) e.requestKeyFrame();
    }

    private void sendFormat() {
        Size size = encodeSize;
        if (size == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("width", size.getWidth());
            o.put("height", size.getHeight());
            o.put("rotation", rotationDegrees);
            o.put("mirror", mirror);
            enqueue(new Out(CamStream.TYPE_FORMAT, o.toString().getBytes(StandardCharsets.UTF_8), false));
        } catch (Exception e) {
            Log.w(TAG, "送出格式失敗", e);
        }
    }

    private void sendState() {
        try {
            JSONObject o = new JSONObject();
            o.put("recording", recording);
            enqueue(new Out(CamStream.TYPE_STATE, o.toString().getBytes(StandardCharsets.UTF_8), false));
        } catch (Exception e) {
            Log.w(TAG, "送出狀態失敗", e);
        }
    }

    // ---- 編碼 ----

    /** 手機有沒有能即時編碼 width×height@fps 的 H.264 編碼器（live-camera-4k D2；直橫都試）。 */
    static boolean canEncode(int width, int height, int fps) {
        try {
            for (android.media.MediaCodecInfo info
                    : new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!info.isEncoder()) continue;
                for (String type : info.getSupportedTypes()) {
                    if (!MediaFormat.MIMETYPE_VIDEO_AVC.equalsIgnoreCase(type)) continue;
                    MediaCodecInfo.VideoCapabilities caps = info.getCapabilitiesForType(type).getVideoCapabilities();
                    if (caps == null) continue;
                    if (caps.areSizeAndRateSupported(width, height, fps) || caps.areSizeAndRateSupported(height, width, fps)) {
                        Log.i(TAG, "編碼器 " + info.getName() + " 支援 " + width + "x" + height + "@" + fps);
                        return true;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "查詢編碼器失敗", e);
        }
        Log.i(TAG, "沒有編碼器支援 " + width + "x" + height + "@" + fps);
        return false;
    }

    /** 給 CameraX Preview 的 SurfaceProvider：畫面送進硬體編碼器。 */
    Preview.SurfaceProvider surfaceProvider() {
        return this::onSurfaceRequested;
    }

    private void onSurfaceRequested(@NonNull SurfaceRequest request) {
        Size size = request.getResolution();
        final int w = size.getWidth(), h = size.getHeight();
        Log.i(TAG, "鏡頭畫面 " + w + "x" + h + " 送進編碼器，位元率 " + CamStream.bitrateFor(w, h));
        main.post(() -> listener.onStreamSize(w, h));
        final Encoder e;
        try {
            e = new Encoder(w, h);
        } catch (Exception ex) {
            Log.e(TAG, "無法建立 " + w + "x" + h + " 編碼器", ex);
            request.willNotProvideSurface();
            main.post(() -> listener.onEncoderFailed(w, h));
            return;
        }
        Encoder old = encoder;
        encoder = e;
        if (old != null) old.release();
        encodeSize = size;
        codecConfig = null;
        request.setTransformationInfoListener(ContextCompat.getMainExecutor(context), info -> {
            rotationDegrees = info.getRotationDegrees();
            sendFormat();
        });
        sendFormat();
        e.start();
        request.provideSurface(e.inputSurface, ContextCompat.getMainExecutor(context), result -> {
            e.release();
            if (encoder == e) encoder = null;
        });
    }

    /**
     * 給「投螢幕」用（screen-mirror-hotspot D1）：建一個 width×height 的編碼器並回傳它的輸入 Surface，
     * 由呼叫端接到 VirtualDisplay。舊的編碼器會先釋放（呼叫端應先把 VirtualDisplay 的 Surface 拿掉）。
     * 螢幕畫面本來就是正的：旋轉 0、不鏡像。失敗回傳 null，並通知 onEncoderFailed。
     */
    Surface startScreenEncoder(int width, int height) {
        releaseEncoder();
        final Encoder e;
        try {
            e = new Encoder(width, height);
        } catch (Exception ex) {
            Log.e(TAG, "無法建立 " + width + "x" + height + " 螢幕編碼器", ex);
            main.post(() -> listener.onEncoderFailed(width, height));
            return null;
        }
        encoder = e;
        encodeSize = new Size(width, height);
        codecConfig = null;
        rotationDegrees = 0;
        mirror = false;
        Log.i(TAG, "螢幕畫面 " + width + "x" + height + " 送進編碼器，位元率 " + CamStream.bitrateFor(width, height));
        sendFormat();
        e.start();
        main.post(() -> listener.onStreamSize(width, height));
        return e.inputSurface;
    }

    /** 釋放目前的編碼器（投螢幕時電視中斷，或結束）。 */
    void releaseEncoder() {
        Encoder e = encoder;
        encoder = null;
        if (e != null) e.release();
    }

    /** 一個硬體編碼器：輸入是 Surface，輸出（SPS/PPS 與影格）送進佇列。 */
    private final class Encoder {
        final MediaCodec codec;
        final Surface inputSurface;
        private final AtomicBoolean released = new AtomicBoolean(false);
        private Thread drain;

        Encoder(int width, int height) throws IOException {
            MediaCodec c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            try {
                try {
                    configure(c, width, height, true);
                } catch (Exception first) {
                    // 有些編碼器不接受指定 Baseline／等級，改用預設值
                    Log.w(TAG, "編碼器不接受 Baseline 設定，改用預設", first);
                    c.reset();
                    configure(c, width, height, false);
                }
                inputSurface = c.createInputSurface();
            } catch (RuntimeException ex) {
                c.release(); // 硬體編碼器數量有限，失敗時一定要釋放
                throw ex;
            }
            codec = c;
        }

        private void configure(MediaCodec c, int width, int height, boolean baseline) {
            MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, CamStream.bitrateFor(width, height));
            // 幀率上限（screen-mirror-av-sync D1）：120 Hz 螢幕也只送 60，4K 只送 30。
            // 在編碼前由 Surface 輸入端略過多的畫面；不能在編碼後丟，P 格參照前一格，丟了電視畫面會破碎。
            int maxFps = CamStream.maxFpsFor(width, height);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, maxFps);
            f.setFloat("max-fps-to-encoder", maxFps); // MediaFormat.KEY_MAX_FPS_TO_ENCODER（API 29 公開，舊版也認得）
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) f.setInteger(MediaFormat.KEY_PRIORITY, 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) f.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1);
            if (baseline) {
                f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
                // 4K 需要 Level 5.1；1080p 用 4.1
                f.setInteger(MediaFormat.KEY_LEVEL, (long) width * height > 1920L * 1088
                        ? MediaCodecInfo.CodecProfileLevel.AVCLevel51 : MediaCodecInfo.CodecProfileLevel.AVCLevel41);
            }
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }

        void start() {
            codec.start();
            drain = new Thread(this::drainLoop, "avd-hotspot-encoder");
            drain.start();
        }

        void requestKeyFrame() {
            if (released.get()) return;
            try {
                Bundle b = new Bundle();
                b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                codec.setParameters(b);
            } catch (Exception ignored) {
            }
        }

        private void drainLoop() {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            byte[] buf = new byte[0];
            while (!released.get()) {
                int index;
                try {
                    index = codec.dequeueOutputBuffer(info, 10_000);
                } catch (Exception e) {
                    return;
                }
                if (index < 0) continue;
                try {
                    ByteBuffer out = codec.getOutputBuffer(index);
                    if (out != null && info.size > 0) {
                        if (buf.length < info.size) buf = new byte[info.size];
                        out.position(info.offset);
                        out.get(buf, 0, info.size);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            byte[] config = java.util.Arrays.copyOf(buf, info.size);
                            codecConfig = config;
                            sendFormat();
                            enqueue(new Out(CamStream.TYPE_CONFIG, config, false));
                        } else {
                            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                            // proto 2 起預留送出時間欄位，寫出時才蓋上時間；舊版接收端維持原格式
                            long timeSlot = tvProto >= 2 ? 0L : CamStream.NO_TIME;
                            enqueue(new Out(CamStream.TYPE_FRAME,
                                    CamStream.encodeFrame(key, info.presentationTimeUs, timeSlot, buf, 0, info.size), key));
                        }
                    }
                    codec.releaseOutputBuffer(index, false);
                } catch (Exception e) {
                    if (!released.get()) Log.w(TAG, "讀取編碼輸出失敗", e);
                    return;
                }
            }
        }

        void release() {
            if (!released.compareAndSet(false, true)) return;
            try {
                codec.stop();
            } catch (Exception ignored) {
            }
            try {
                codec.release();
            } catch (Exception ignored) {
            }
            inputSurface.release();
        }
    }
}
