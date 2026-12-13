package com.mattpocock.avd;

import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一次投放：連線 → 啟動預設媒體接收器 → 載入媒體 → 控制與追蹤狀態，直到結束（design.md D3、D7）。
 *
 * {@link #start} 會阻塞到電視確認已載入媒體（或失敗）為止，供外掛在背景執行緒呼叫後回覆前端。
 * 之後的狀態變化與結束都經由 {@link Callback} 通知，結束只通知一次。
 */
final class CastSession implements CastChannel.Listener {

    private static final String TAG = "CastSession";
    private static final long LAUNCH_TIMEOUT_S = 20;
    private static final long LOAD_TIMEOUT_S = 30;
    private static final long POLL_INTERVAL_MS = 1000;
    /** 啟動播放器失敗時的重試：電視剛關閉上一個播放器時會暫時回 SYSTEM_ERROR。 */
    private static final int LAUNCH_ATTEMPTS = 3;
    private static final long LAUNCH_RETRY_DELAY_MS = 1500;

    interface Callback {
        void onState(CastProtocol.MediaState state);

        /** 投放結束。error 為 true 時 message 說明原因；使用者按停止時 error 為 false、message 為 null。 */
        void onEnded(boolean error, String message);

        /** 電視回報音量（啟動時，以及音量被手機或遙控器改變時）。 */
        default void onVolume(CastProtocol.Volume volume) {
        }
    }

    private final String host;
    private final Callback callback;
    private final AtomicInteger requestIds = new AtomicInteger(1);
    private final AtomicBoolean ended = new AtomicBoolean(false);

    private CastChannel channel;
    private ScheduledExecutorService poller;

    private volatile String transportId;
    private volatile String receiverSessionId;
    private volatile int mediaSessionId = -1;
    private volatile double lastDuration = -1;
    private volatile boolean loaded;

    // 每次 LAUNCH／LOAD 都換一個新的閂；舊的閂由 stop()／斷線一併放行
    private volatile CountDownLatch launched = new CountDownLatch(1);
    private volatile CountDownLatch mediaLoaded = new CountDownLatch(1);
    private volatile String launchError;
    private volatile String loadError;
    /** 換片中：舊影片的狀態（電視會回報 INTERRUPTED）不可當成投放結束。 */
    private volatile boolean loading;
    private volatile int loadRequestId = -1;
    /** 換片前的 mediaSessionId；之後屬於它的狀態一律忽略。 */
    private volatile int staleMediaSessionId = -2;

    CastSession(String host, Callback callback) {
        this.host = host;
        this.callback = callback;
    }

    /** 連線並開始播放；成功返回時電視已接受媒體。失敗時丟出含中文說明的例外，連線已關閉。 */
    void start(String url, String contentType, String title) throws IOException {
        try {
            channel = new CastChannel(host, this);
            channel.connect();
            channel.send(CastProtocol.RECEIVER_ID, CastProtocol.NS_CONNECTION, CastProtocol.simple("CONNECT"));
            launchWithRetry();
            channel.send(transportId, CastProtocol.NS_CONNECTION, CastProtocol.simple("CONNECT"));
            loadMedia(url, contentType, title, 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            abort();
            throw new IOException("投放被中斷");
        } catch (IOException e) {
            abort();
            throw e;
        }
        loaded = true;
        poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "cast-status");
            t.setDaemon(true);
            return t;
        });
        poller.scheduleWithFixedDelay(this::poll, POLL_INTERVAL_MS, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * 在已開啟的播放器上換片：只送新的 LOAD，不關閉也不重新啟動播放器。
     * 失敗時丟出例外但不關閉連線，由呼叫者決定是否改為重新連線。
     */
    void load(String url, String contentType, String title) throws IOException {
        load(url, contentType, title, 0);
    }

    /** 同上，從 startSeconds 開始播放。 */
    void load(String url, String contentType, String title, double startSeconds) throws IOException {
        if (!loaded || ended.get() || channel == null || !channel.isOpen() || transportId == null) {
            throw new IOException("目前沒有正在投放的影片");
        }
        loading = true;
        try {
            loadMedia(url, contentType, title, startSeconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("投放被中斷");
        } finally {
            loading = false;
        }
    }

    /** 本連線已在播放，可直接換片。 */
    boolean canReuse() {
        return loaded && !ended.get() && channel != null && channel.isOpen() && transportId != null;
    }

    String host() {
        return host;
    }

    private void launchWithRetry() throws IOException, InterruptedException {
        for (int attempt = 1; ; attempt++) {
            launchError = null;
            launched = new CountDownLatch(1);
            channel.send(CastProtocol.RECEIVER_ID, CastProtocol.NS_RECEIVER,
                    CastProtocol.launch(nextId(), CastProtocol.DEFAULT_MEDIA_RECEIVER));
            if (!launched.await(LAUNCH_TIMEOUT_S, TimeUnit.SECONDS)) {
                throw new IOException("電視沒有開啟播放器（等候逾時）");
            }
            if (launchError == null) return;
            if (ended.get() || attempt >= LAUNCH_ATTEMPTS || channel == null || !channel.isOpen()) {
                throw new IOException("電視無法開啟播放器：" + launchError);
            }
            Log.w(TAG, "開啟播放器失敗（" + launchError + "），第 " + attempt + " 次，稍後重試");
            Thread.sleep(LAUNCH_RETRY_DELAY_MS);
        }
    }

    private void loadMedia(String url, String contentType, String title, double startSeconds)
            throws IOException, InterruptedException {
        loadError = null;
        staleMediaSessionId = mediaSessionId >= 0 ? mediaSessionId : -2;
        CountDownLatch latch = new CountDownLatch(1);
        mediaLoaded = latch;
        int rid = nextId();
        loadRequestId = rid;
        channel.send(transportId, CastProtocol.NS_MEDIA, CastProtocol.load(rid, url, contentType, title, startSeconds));
        if (!latch.await(LOAD_TIMEOUT_S, TimeUnit.SECONDS)) {
            throw new IOException("電視沒有開始播放（等候逾時），請確認手機與電視在同一個網路");
        }
        if (loadError != null) throw new IOException(loadError);
    }

    void pause() throws IOException {
        sendMedia("PAUSE");
    }

    void resume() throws IOException {
        sendMedia("PLAY");
    }

    /** 設定電視播放器的音量（0–1）。 */
    void setVolume(double level) throws IOException {
        sendReceiver(CastProtocol.setVolume(nextId(), level));
    }

    void setMuted(boolean muted) throws IOException {
        sendReceiver(CastProtocol.setMuted(nextId(), muted));
    }

    private void sendReceiver(JSONObject message) throws IOException {
        if (channel == null || !channel.isOpen() || ended.get()) {
            throw new IOException("目前沒有正在投放的影片");
        }
        channel.send(CastProtocol.RECEIVER_ID, CastProtocol.NS_RECEIVER, message);
    }

    /** 跳到指定位置（秒）。 */
    void seek(double positionSeconds) throws IOException {
        if (channel == null || !channel.isOpen() || transportId == null || mediaSessionId < 0) {
            throw new IOException("目前沒有正在投放的影片");
        }
        channel.send(transportId, CastProtocol.NS_MEDIA, CastProtocol.seek(nextId(), mediaSessionId, positionSeconds));
    }

    /** 使用者按停止：停止播放並關閉電視上的播放器，電視回到原本畫面。 */
    void stop() {
        if (!ended.compareAndSet(false, true)) return;
        stopPolling();
        // 仍在啟動階段時讓 start() 立刻返回，不必等到逾時
        if (launched.getCount() > 0) {
            launchError = "已取消";
            launched.countDown();
        }
        if (mediaLoaded.getCount() > 0) {
            loadError = "已取消";
            mediaLoaded.countDown();
        }
        try {
            if (channel != null && channel.isOpen()) {
                if (transportId != null && mediaSessionId >= 0) {
                    channel.send(transportId, CastProtocol.NS_MEDIA,
                            CastProtocol.mediaCommand("STOP", nextId(), mediaSessionId));
                }
                if (receiverSessionId != null && !receiverSessionId.isEmpty()) {
                    channel.send(CastProtocol.RECEIVER_ID, CastProtocol.NS_RECEIVER,
                            CastProtocol.stopReceiverApp(nextId(), receiverSessionId));
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "停止指令送出失敗（連線可能已中斷）", e);
        } finally {
            if (channel != null) channel.close();
        }
        callback.onEnded(false, null);
    }

    // ---- CastChannel.Listener ----

    @Override
    public void onMessage(String namespace, String sourceId, JSONObject payload) {
        String type = payload.optString("type");
        if (CastProtocol.NS_RECEIVER.equals(namespace)) {
            if ("RECEIVER_STATUS".equals(type)) {
                CastProtocol.Volume volume = CastProtocol.parseReceiverVolume(payload);
                if (volume != null && !ended.get()) callback.onVolume(volume);
                CastProtocol.AppInfo app = CastProtocol.findApp(payload, CastProtocol.DEFAULT_MEDIA_RECEIVER);
                if (launched.getCount() > 0) {
                    if (app != null) {
                        transportId = app.transportId;
                        receiverSessionId = app.sessionId;
                        launched.countDown();
                    }
                } else if (loaded && app == null) {
                    // 使用者用遙控器離開播放器，或在電視上開了別的 App
                    finish(false, "電視已關閉播放器");
                }
            } else if ("LAUNCH_ERROR".equals(type)) {
                launchError = payload.optString("reason", "LAUNCH_ERROR");
                launched.countDown();
            }
        } else if (CastProtocol.NS_MEDIA.equals(namespace)) {
            if ("MEDIA_STATUS".equals(type)) {
                CastProtocol.MediaState s = CastProtocol.parseMediaStatus(payload);
                if (s == null) return;
                boolean loadReply = payload.optInt("requestId", 0) == loadRequestId;
                if (s.mediaSessionId >= 0 && s.mediaSessionId == staleMediaSessionId) {
                    // 換片前那部影片的狀態（電視會回報 INTERRUPTED），除非就是 LOAD 的回覆（電視沿用了同一個編號）
                    if (!loadReply) return;
                    staleMediaSessionId = -2;
                }
                if (s.mediaSessionId >= 0) mediaSessionId = s.mediaSessionId;
                if (s.duration >= 0) lastDuration = s.duration;
                if (mediaLoaded.getCount() > 0) {
                    if (s.isError()) loadError = "電視無法播放這個檔案（格式可能不支援）";
                    mediaLoaded.countDown();
                    if (s.isError()) return;
                }
                CastProtocol.MediaState withDuration = s.duration >= 0 ? s
                        : new CastProtocol.MediaState(s.mediaSessionId, s.playerState, s.idleReason, s.currentTime, lastDuration);
                if (!ended.get()) callback.onState(withDuration);
                if (loaded && !loading && s.isEnded()) {
                    if (s.isError()) finish(true, "電視無法播放這個檔案（格式可能不支援）");
                    else finish(false, "FINISHED".equals(s.idleReason) ? "播放完畢" : "電視已停止播放");
                }
            } else if ("LOAD_FAILED".equals(type) || "LOAD_CANCELLED".equals(type)
                    || "INVALID_REQUEST".equals(type) || "INVALID_PLAYER_STATE".equals(type)) {
                if (mediaLoaded.getCount() > 0) {
                    String reason = payload.optString("reason", "");
                    String detail = type + (reason.isEmpty() ? "" : "，" + reason);
                    loadError = "LOAD_FAILED".equals(type)
                            ? "電視無法播放這個檔案（格式可能不支援；" + detail + "）"
                            : "電視拒絕播放（" + detail + "）";
                    mediaLoaded.countDown();
                }
            }
        } else if (CastProtocol.NS_CONNECTION.equals(namespace)) {
            if ("CLOSE".equals(type) && loaded && sourceId != null && sourceId.equals(transportId)) {
                finish(false, "電視已關閉播放器");
            }
        }
    }

    @Override
    public void onClosed(Exception reason) {
        if (reason == null) return;
        // 啟動階段的等待者要立刻醒來，不必等到逾時
        if (launched.getCount() > 0) {
            launchError = "連線中斷";
            launched.countDown();
        }
        if (mediaLoaded.getCount() > 0) {
            loadError = "與電視的連線中斷";
            mediaLoaded.countDown();
        }
        if (loaded) finish(true, "與電視的連線中斷：" + reason.getMessage());
    }

    // ---- 內部 ----

    private void poll() {
        try {
            if (transportId != null && channel != null && channel.isOpen()) {
                channel.send(transportId, CastProtocol.NS_MEDIA, CastProtocol.getStatus(nextId()));
            }
        } catch (IOException e) {
            Log.d(TAG, "查詢狀態失敗：" + e.getMessage());
        }
    }

    private void sendMedia(String type) throws IOException {
        if (channel == null || !channel.isOpen() || transportId == null || mediaSessionId < 0) {
            throw new IOException("目前沒有正在投放的影片");
        }
        channel.send(transportId, CastProtocol.NS_MEDIA, CastProtocol.mediaCommand(type, nextId(), mediaSessionId));
    }

    /** 非使用者發起的結束（播完、電視端關閉、斷線）：關閉連線並通知一次。 */
    private void finish(boolean error, String message) {
        if (!ended.compareAndSet(false, true)) return;
        stopPolling();
        if (channel != null) channel.close();
        callback.onEnded(error, message);
    }

    /** 啟動失敗時收拾連線，不通知 onEnded（失敗已由 start 的例外回報）。 */
    private void abort() {
        ended.set(true);
        stopPolling();
        if (channel != null) channel.close();
    }

    private void stopPolling() {
        if (poller != null) poller.shutdownNow();
    }

    private int nextId() {
        return requestIds.getAndIncrement();
    }
}
