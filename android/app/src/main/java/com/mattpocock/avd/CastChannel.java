package com.mattpocock.avd;

import android.util.Log;

import org.json.JSONObject;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 與電視 8009 埠的 Cast 連線：TLS、封包收發、心跳與斷線偵測（design.md D1、D3）。
 *
 * 只負責「把 JSON 送到某個命名空間／目的地」與「把收到的 JSON 交給 Listener」；
 * 要送什麼、何時送由 {@link CastSession} 決定。
 */
final class CastChannel implements Closeable {

    private static final String TAG = "CastChannel";
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final long PING_INTERVAL_MS = 5000;
    /** 超過這麼久沒有收到任何訊息即視為斷線（電視關機、離開熱點）。 */
    private static final long SILENCE_LIMIT_MS = 15000;

    interface Listener {
        void onMessage(String namespace, String sourceId, JSONObject payload);

        /** 連線已中斷；reason 為 null 表示是本端主動關閉。只會呼叫一次。 */
        void onClosed(Exception reason);
    }

    private final String host;
    private final Listener listener;
    private SSLSocket socket;
    private OutputStream out;
    private ScheduledExecutorService heartbeat;
    private final Object writeLock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile long lastReceivedAt;

    CastChannel(String host, Listener listener) {
        this.host = host;
        this.listener = listener;
    }

    /** 建立 TLS 連線並啟動讀取與心跳。失敗時丟出例外，不會呼叫 onClosed。 */
    void connect() throws IOException {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            // Chromecast 使用自簽憑證，所有第三方實作皆略過驗證（proposal.md R5）。
            // 這個 SSLContext 只用於這條連往區網電視的連線，不影響 App 其他網路連線。
            ctx.init(null, new TrustManager[]{new TrustAllManager()}, new SecureRandom());
            Socket plain = new Socket();
            plain.connect(new InetSocketAddress(host, CastProtocol.CAST_PORT), CONNECT_TIMEOUT_MS);
            socket = (SSLSocket) ctx.getSocketFactory().createSocket(plain, host, CastProtocol.CAST_PORT, true);
            socket.setSoTimeout(0);
            socket.startHandshake();
            out = socket.getOutputStream();
        } catch (IOException e) {
            closeQuietly();
            throw e;
        } catch (Exception e) {
            closeQuietly();
            throw new IOException("無法建立與電視的加密連線：" + e.getMessage(), e);
        }
        lastReceivedAt = System.currentTimeMillis();

        Thread reader = new Thread(this::readLoop, "cast-reader");
        reader.setDaemon(true);
        reader.start();

        // 兩條執行緒：心跳的寫入可能因電視消失而卡住（TCP 重傳可達數分鐘），
        // 斷線檢查必須在另一條執行緒上，才能及時關閉 socket 讓卡住的寫入失敗返回。
        heartbeat = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "cast-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeat.scheduleWithFixedDelay(() -> {
            try {
                send(CastProtocol.RECEIVER_ID, CastProtocol.NS_HEARTBEAT, CastProtocol.simple("PING"));
            } catch (IOException e) {
                shutdown(e);
            }
        }, PING_INTERVAL_MS, PING_INTERVAL_MS, TimeUnit.MILLISECONDS);
        heartbeat.scheduleWithFixedDelay(() -> {
            if (System.currentTimeMillis() - lastReceivedAt > SILENCE_LIMIT_MS) {
                shutdown(new IOException("電視已超過 " + (SILENCE_LIMIT_MS / 1000) + " 秒沒有回應"));
            }
        }, 1000, 1000, TimeUnit.MILLISECONDS);
    }

    /** 送出一則 JSON 訊息。多執行緒呼叫時以 writeLock 保證封包不交錯。 */
    void send(String destinationId, String namespace, JSONObject payload) throws IOException {
        byte[] frame = CastMessageCodec.frame(
                CastMessageCodec.encode(CastProtocol.SENDER_ID, destinationId, namespace, payload.toString()));
        synchronized (writeLock) {
            if (closed.get() || out == null) throw new IOException("與電視的連線已關閉");
            out.write(frame);
            out.flush();
        }
    }

    boolean isOpen() {
        return !closed.get();
    }

    @Override
    public void close() {
        shutdown(null);
    }

    private void readLoop() {
        try {
            DataInputStream in = new DataInputStream(socket.getInputStream());
            byte[] header = new byte[4];
            while (!closed.get()) {
                in.readFully(header);
                byte[] body = new byte[CastMessageCodec.frameLength(header)];
                in.readFully(body);
                lastReceivedAt = System.currentTimeMillis();
                CastMessageCodec.Message m = CastMessageCodec.decode(body);
                if (m.payloadUtf8 == null) continue;
                JSONObject payload;
                try {
                    payload = new JSONObject(m.payloadUtf8);
                } catch (Exception e) {
                    Log.w(TAG, "略過無法解析的訊息：" + m.payloadUtf8);
                    continue;
                }
                if (CastProtocol.NS_HEARTBEAT.equals(m.namespace)) {
                    if ("PING".equals(payload.optString("type"))) {
                        send(m.sourceId, CastProtocol.NS_HEARTBEAT, CastProtocol.simple("PONG"));
                    }
                    continue;
                }
                try {
                    listener.onMessage(m.namespace, m.sourceId, payload);
                } catch (Exception e) {
                    Log.e(TAG, "處理電視訊息時發生錯誤", e);
                }
            }
        } catch (Exception e) {
            if (!closed.get()) shutdown(e instanceof IOException ? (IOException) e : new IOException(e));
        }
    }

    private void shutdown(Exception reason) {
        if (!closed.compareAndSet(false, true)) return;
        if (heartbeat != null) heartbeat.shutdownNow();
        closeQuietly();
        try {
            listener.onClosed(reason);
        } catch (Exception e) {
            Log.e(TAG, "onClosed 發生錯誤", e);
        }
    }

    private void closeQuietly() {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
            // 已在關閉中
        }
    }

    /** 接受任何憑證；僅用於 Chromecast 的自簽憑證（見 connect 的說明）。 */
    @SuppressWarnings("CustomX509TrustManager")
    private static final class TrustAllManager implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {}

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {}

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
