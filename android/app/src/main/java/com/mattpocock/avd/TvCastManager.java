package com.mattpocock.avd;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import org.json.JSONObject;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;

import fi.iki.elonen.NanoHTTPD;

/**
 * 投放的生命週期：串流伺服器、Cast 連線與前景服務的啟停都在這裡串起來。
 *
 * 以單例存在於 App 程序中，而不是綁在外掛上 —— 投放期間畫面可能被關掉（WebView 銷毀），
 * 但只要前景服務還在，投放就要繼續，通知列的「停止」也要能找到它（design.md D8）。
 */
final class TvCastManager {

    private static final String TAG = "TvCastManager";

    /** 投放狀態變化的接收者（外掛）；畫面不存在時為 null，狀態仍照常維護。 */
    interface Listener {
        void onCastStatus(JSONObject status);
    }

    /** 投放失敗，附上給前端判斷下一步的代碼。 */
    static final class CastFailure extends IOException {
        /**
         * UNREACHABLE：連不上電視（可能關機或換了 IP，前端會重新搜尋）；NO_SUBNET：不在同一網路；
         * CANCELLED：啟動途中使用者按了停止；CAST_FAILED：其他。
         */
        final String code;

        CastFailure(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }
    }

    private static TvCastManager instance;

    static synchronized TvCastManager get(Context context) {
        if (instance == null) instance = new TvCastManager(context.getApplicationContext());
        return instance;
    }

    private final Context app;
    /** 讓 cast() 依序執行；啟動可能阻塞數十秒，停止與收尾不可等這把鎖。 */
    private final Object castLock = new Object();
    /** 保護串流伺服器的建立與關閉。 */
    private final Object serverLock = new Object();
    private volatile Listener listener;

    private CastMediaServer server;
    private volatile CastSession session;

    private volatile boolean active;
    private volatile String host = "";
    private volatile String deviceName = "";
    private volatile String title = "";
    private volatile String playerState = "";
    private volatile double currentTime;
    private volatile double duration = -1;
    /** 電視播放器音量（0–1）；電視尚未回報時為 -1。 */
    private volatile double volumeLevel = -1;
    private volatile boolean muted;
    /** 只聽聲音：以音訊類型載入影片檔，電視畫面為黑底加標題。 */
    private volatile boolean audioOnly;
    /** 目前投放的檔案與其原本類型，供切換「只聽聲音」時重新載入。 */
    private volatile Uri castUri;
    private volatile String castMime;

    private TvCastManager(Context app) {
        this.app = app;
    }

    void setListener(Listener l) {
        listener = l;
    }

    void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    /**
     * 開始投放；阻塞到電視接受媒體為止。
     *
     * 同一台電視已在投放時沿用同一個播放器換片（只送新的 LOAD）：先關閉播放器再立即重新啟動，
     * 電視會因上一個播放器還在關閉而回 SYSTEM_ERROR（v1.0.145 實機回報）。換片失敗才結束舊投放、重新連線。
     */
    void cast(String targetHost, String name, Uri uri, String mediaTitle, String mime, boolean audioOnlyMode)
            throws CastFailure {
        String loadMime = audioOnlyMode ? CastProtocol.audioOnlyMime(mime) : mime;
        CastSession previous = session;
        boolean reuse = previous != null && previous.canReuse() && previous.host().equals(targetHost);
        if (previous != null && !reuse) previous.stop();

        synchronized (castLock) {
            String local = CastProtocol.pickSameSubnet(CastDiscovery.localAddresses(), targetHost);
            if (local == null) {
                throw new CastFailure("NO_SUBNET",
                        "手機與電視（" + targetHost + "）不在同一個網路，請確認電視已連上手機的熱點或同一台路由器", null);
            }

            host = targetHost;
            deviceName = name == null || name.isEmpty() ? targetHost : name;
            title = mediaTitle == null ? "" : mediaTitle;
            playerState = "LOADING";
            currentTime = 0;
            duration = -1;
            audioOnly = audioOnlyMode;
            castUri = uri;
            castMime = mime;

            if (reuse && session == previous && previous.canReuse()) {
                String url = prepareUrl(local, uri, mediaTitle, mime);
                CastService.start(app, deviceName, title); // 更新通知列的標題
                try {
                    previous.load(url, loadMime, title);
                    active = true;
                    Log.i(TAG, "換片：" + deviceName + "：" + title + " ← " + url);
                    publish(null, false);
                    return;
                } catch (IOException e) {
                    if (session != previous) throw new CastFailure("CANCELLED", "已取消投放", e);
                    Log.w(TAG, "沿用播放器換片失敗，改為重新連線", e);
                    previous.stop();
                    // stop() 會收掉串流伺服器，以下重新準備
                    host = targetHost;
                    deviceName = name == null || name.isEmpty() ? targetHost : name;
                    title = mediaTitle == null ? "" : mediaTitle;
                    playerState = "LOADING";
                }
            }

            String url = prepareUrl(local, uri, mediaTitle, mime);
            volumeLevel = -1; // 新連線：等電視回報
            muted = false;
            // 先進前景：連線與載入可能要數秒，期間畫面被關掉也不該中斷
            CastService.start(app, deviceName, title);

            SessionCallback cb = new SessionCallback();
            CastSession s = new CastSession(targetHost, cb);
            cb.owner = s;
            session = s;
            try {
                s.start(url, loadMime, title);
            } catch (IOException e) {
                if (session != s) {
                    // 啟動途中被 stop() 收掉了
                    throw new CastFailure("CANCELLED", "已取消投放", e);
                }
                cleanup();
                if (e instanceof ConnectException || e instanceof NoRouteToHostException
                        || e instanceof SocketTimeoutException) {
                    throw new CastFailure("UNREACHABLE",
                            "連不上電視（" + targetHost + "），電視可能已關機或換了 IP", e);
                }
                throw new CastFailure("CAST_FAILED", e.getMessage(), e);
            }
            active = true;
            Log.i(TAG, "投放中：" + deviceName + "：" + title + " ← " + url);
        }
        publish(null, false);
    }

    /** 確保串流伺服器在執行，換上這個檔案並回傳電視要讀的網址（舊網址隨即失效）。 */
    private String prepareUrl(String local, Uri uri, String mediaTitle, String mime) throws CastFailure {
        synchronized (serverLock) {
            try {
                if (server == null || !server.isAlive()) {
                    server = new CastMediaServer(app);
                    server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true);
                }
                return "http://" + local + ":" + server.getListeningPort() + server.setMedia(uri, mediaTitle, mime);
            } catch (IOException e) {
                server = null;
                throw new CastFailure("CAST_FAILED", "無法啟動串流服務：" + e.getMessage(), e);
            }
        }
    }

    void pause() throws IOException {
        CastSession s = session;
        if (s == null) throw new IOException("目前沒有正在投放的影片");
        s.pause();
    }

    void resume() throws IOException {
        CastSession s = session;
        if (s == null) throw new IOException("目前沒有正在投放的影片");
        s.resume();
    }

    /**
     * 切換「只聽聲音／顯示畫面」：同一個檔案以另一種類型、從目前位置重新載入，沿用同一個播放器。
     */
    void setAudioOnly(boolean value) throws IOException {
        synchronized (castLock) {
            CastSession s = session;
            Uri uri = castUri;
            if (s == null || !s.canReuse() || uri == null) throw new IOException("目前沒有正在投放的影片");
            if (value == audioOnly) return;
            String local = CastProtocol.pickSameSubnet(CastDiscovery.localAddresses(), s.host());
            if (local == null) throw new IOException("手機與電視不在同一個網路");
            double position = Math.max(0, currentTime);
            String url = prepareUrl(local, uri, title, castMime);
            String loadMime = value ? CastProtocol.audioOnlyMime(castMime) : castMime;
            playerState = "LOADING";
            s.load(url, loadMime, title, position);
            audioOnly = value;
            Log.i(TAG, (value ? "改為只聽聲音" : "改為顯示畫面") + "，自 " + position + " 秒接續");
        }
        publish(null, false);
    }

    void setVolume(double level) throws IOException {
        CastSession s = session;
        if (s == null) throw new IOException("目前沒有正在投放的影片");
        double clamped = Math.max(0, Math.min(1, level));
        s.setVolume(clamped);
        volumeLevel = clamped;
    }

    void setMuted(boolean value) throws IOException {
        CastSession s = session;
        if (s == null) throw new IOException("目前沒有正在投放的影片");
        s.setMuted(value);
        muted = value;
    }

    void seek(double positionSeconds) throws IOException {
        CastSession s = session;
        if (s == null) throw new IOException("目前沒有正在投放的影片");
        s.seek(positionSeconds);
        currentTime = Math.max(0, positionSeconds);
    }

    /** 停止投放（按鈕或通知列）。沒有投放時什麼都不做，但仍確保前景服務已結束。 */
    void stop() {
        CastSession s = session;
        if (s != null) {
            s.stop();
        } else {
            CastService.stop(app);
        }
    }

    JSONObject state() {
        JSONObject o = new JSONObject();
        try {
            o.put("active", active);
            o.put("host", host);
            o.put("deviceName", deviceName);
            o.put("title", title);
            o.put("playerState", playerState);
            o.put("currentTime", currentTime);
            o.put("duration", duration);
            o.put("volume", volumeLevel);
            o.put("muted", muted);
            o.put("audioOnly", audioOnly);
        } catch (Exception ignored) {
            // put 只在鍵為 null 或數值為 NaN 時失敗，這裡都不會發生
        }
        return o;
    }

    private void cleanup() {
        session = null;
        active = false;
        synchronized (serverLock) {
            if (server != null) {
                server.clearMedia();
                server.stop();
                server = null;
            }
        }
        CastService.stop(app);
    }

    private void publish(String message, boolean error) {
        Listener l = listener;
        if (l == null) return;
        JSONObject o = state();
        try {
            if (message != null) o.put("message", message);
            if (!active) o.put("ended", true);
            if (error) o.put("error", true);
        } catch (Exception ignored) {
            // 同 state()
        }
        try {
            l.onCastStatus(o);
        } catch (Exception e) {
            Log.w(TAG, "通知畫面失敗", e);
        }
    }

    private final class SessionCallback implements CastSession.Callback {
        /** 這個回呼所屬的投放；舊投放遲來的通知不可收掉新投放。 */
        volatile CastSession owner;

        @Override
        public void onState(CastProtocol.MediaState s) {
            if (!active || session != owner) return;
            playerState = s.playerState;
            currentTime = s.currentTime;
            if (s.duration >= 0) duration = s.duration;
            publish(null, false);
        }

        @Override
        public void onVolume(CastProtocol.Volume v) {
            if (session != owner) return;
            volumeLevel = v.level;
            muted = v.muted;
            if (active) publish(null, false);
        }

        @Override
        public void onEnded(boolean error, String message) {
            if (session != owner) return;
            boolean wasActive = active;
            cleanup();
            playerState = "IDLE";
            if (wasActive) publish(message, error);
        }
    }
}
