package com.mattpocock.avd.tvreceiver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import com.mattpocock.avd.camstream.CamStream;

import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;

/**
 * 常駐監聽 8765 埠（OpenSpec live-camera-hotspot design.md D2、D6）。
 *
 * 手機連上並送出正確的開頭標記後，回一行 JSON（名稱、螢幕寬高），建立 {@link ReceiverSession}，
 * 並開啟全螢幕的 {@link ReceiverActivity}。同時只服務一支手機：新連線取代舊連線（電視的硬體解碼器只能開一個）。
 *
 * 同一個程序內另有記憶體監控 {@link MemMonitor}（OpenSpec tv-memory-monitor）；開頭標記為 AVDMEM01 的連線
 * 回一行記憶體狀態 JSON 後關閉，不影響影像連線。
 */
public class ReceiverService extends Service {

    static final String TAG = "AvdTvReceiver";
    private static final String CHANNEL = "receiver";
    private static final int NOTIFICATION_ID = 1;
    /** 開頭標記與回應的讀取逾時；之後的資料逾時（手機沒有畫面時每秒送 PING）。 */
    private static final int HANDSHAKE_TIMEOUT_MS = 5000;
    static final int STREAM_TIMEOUT_MS = 6000;
    /** 4K 的資料量是 1080p 的 4 倍：接收緩衝至少 1 MiB（live-camera-4k D4）。 */
    static final int RECEIVE_BUFFER = 1024 * 1024;

    private static volatile ReceiverSession current;

    private ServerSocket server;
    private Thread acceptThread;
    private volatile boolean running;
    private MemMonitor memMonitor;
    /** 給等待畫面的記憶體區塊（tv-memory-panel）讀取；服務未啟動時為 null。 */
    private static volatile MemMonitor sharedMonitor;
    /** 自動更新（OpenSpec app-auto-update D4）。 */
    private TvUpdater updater;

    static void start(Context context) {
        Intent intent = new Intent(context, ReceiverService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    /** 目前的連線；沒有時為 null。 */
    static MemMonitor memMonitor() {
        return sharedMonitor;
    }

    static ReceiverSession current() {
        return current;
    }

    static void clearIf(ReceiverSession s) {
        if (current == s) current = null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "TVReceiver 版本 " + BuildConfigHolder.versionLabel(this)); // screen-mirror-av-sync D6
        goForeground();
        try {
            memMonitor = new MemMonitor(this);
            memMonitor.start();
            sharedMonitor = memMonitor;
        } catch (Exception e) {
            // 監控失敗不能影響鏡頭接收
            memMonitor = null;
            Log.e(TAG, "記憶體監控無法啟動", e);
        }
        try {
            updater = new TvUpdater(this);
            updater.start();
        } catch (Exception e) {
            // 自動更新失敗不能影響鏡頭接收
            updater = null;
            Log.e(TAG, "自動更新無法啟動", e);
        }
        running = true;
        acceptThread = new Thread(this::acceptLoop, "avd-receiver-accept");
        acceptThread.start();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
        ReceiverSession s = current;
        if (s != null) s.close("接收服務已停止");
        sharedMonitor = null;
        if (memMonitor != null) memMonitor.stop();
        if (updater != null) updater.stop();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void goForeground() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "鏡頭接收", NotificationManager.IMPORTANCE_MIN));
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        Notification n = b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("AVD 鏡頭接收")
                .setContentText("等待手機傳送鏡頭畫面")
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                if (server == null || server.isClosed()) {
                    server = new ServerSocket();
                    server.setReuseAddress(true);
                    server.setReceiveBufferSize(RECEIVE_BUFFER); // 綁定前設定，連線的 TCP 視窗才放得大
                    server.bind(new InetSocketAddress(CamStream.PORT));
                    Log.i(TAG, "監聽 " + CamStream.PORT + " 埠");
                }
                Socket socket = server.accept();
                new Thread(() -> handshake(socket), "avd-receiver-handshake").start();
            } catch (IOException e) {
                if (!running) return;
                Log.w(TAG, "監聽失敗，稍後重試", e);
                try {
                    if (server != null) server.close();
                } catch (IOException ignored) {
                }
                server = null;
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }

    private void handshake(Socket socket) {
        try {
            socket.setTcpNoDelay(true);
            try {
                socket.setReceiveBufferSize(RECEIVE_BUFFER);
            } catch (Exception e) {
                Log.w(TAG, "無法設定接收緩衝", e);
            }
            socket.setSoTimeout(HANDSHAKE_TIMEOUT_MS);
            // 開頭 8 位元組分辨：AVDCAM01 影像、AVDMEM01 記憶體查詢（tv-memory-monitor D9）
            byte[] head = readHead(socket.getInputStream());
            if (Arrays.equals(head, MemLogic.MAGIC)) {
                replyMemory(socket);
                return;
            }
            if (!Arrays.equals(head, CamStream.MAGIC)) {
                Log.w(TAG, "不是 AVD 的連線，關閉：" + socket.getInetAddress());
                socket.close();
                return;
            }
            CamStream.writeHello(socket.getOutputStream(), helloJson());
            socket.setSoTimeout(STREAM_TIMEOUT_MS);
        } catch (Exception e) {
            Log.w(TAG, "握手失敗", e);
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            return;
        }
        ReceiverSession session = new ReceiverSession(socket);
        ReceiverSession old = current;
        current = session;
        if (old != null) old.close("另一支手機連上了");
        int rcv = -1;
        try {
            rcv = socket.getReceiveBufferSize();
        } catch (Exception ignored) {
        }
        Log.i(TAG, "手機已連上：" + socket.getInetAddress() + " 接收緩衝 " + rcv + " bytes");
        session.start();
        Intent intent = new Intent(this, ReceiverActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(ReceiverActivity.EXTRA_STREAM, true);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "無法開啟全螢幕畫面", e);
        }
    }

    private static byte[] readHead(InputStream in) throws IOException {
        byte[] head = new byte[CamStream.MAGIC.length];
        new DataInputStream(in).readFully(head);
        return head;
    }

    /** 回一行記憶體狀態 JSON 後關閉；先送 FIN 並讀掉對方多送的位元組，避免以 RST 關閉而讓對方收不到回應。 */
    private void replyMemory(Socket socket) {
        try {
            MemMonitor m = memMonitor;
            CamStream.writeHello(socket.getOutputStream(), m != null ? m.json() : "{\"error\":\"monitor unavailable\"}");
            socket.shutdownOutput();
            socket.setSoTimeout(1000);
            InputStream in = socket.getInputStream();
            byte[] drain = new byte[256];
            for (int total = 0; total < 4096; ) {
                int r = in.read(drain);
                if (r < 0) break;
                total += r;
            }
        } catch (Exception e) {
            // 對方先關閉或逾時都正常
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private String helloJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("app", "avd-tv-receiver");
            o.put("version", BuildConfigHolder.versionName(this));
            String name = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                name = Settings.Global.getString(getContentResolver(), Settings.Global.DEVICE_NAME);
            }
            if (name == null || name.trim().isEmpty()) name = Build.MODEL;
            o.put("name", name);
            DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
            Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
            Point size = new Point();
            if (d != null) d.getRealSize(size);
            o.put("width", Math.max(size.x, size.y));
            o.put("height", Math.min(size.x, size.y));
            // live-camera-4k：width／height 是系統畫面層大小；硬體解碼器能解多大另外回報
            HardwareDecoder dec = HardwareDecoder.get();
            o.put("proto", CamStream.PROTOCOL_VERSION);
            o.put("maxDecode", dec.maxDecode);
            o.put("decoder", dec.name);
            o.put("audio", Build.VERSION.SDK_INT >= Build.VERSION_CODES.M); // AudioPlayer 需要 Android 6 // screen-mirror-audio：能播投螢幕的聲音
        } catch (Exception e) {
            Log.e(TAG, "組回應失敗", e);
        }
        return o.toString();
    }

    /** 不依賴 BuildConfig（新版 AGP 預設不產生）。 */
    static final class BuildConfigHolder {
        static String versionName(Context c) {
            try {
                return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "";
            }
        }

        /** 「1.0.173（版本碼 210）」這種格式；取自安裝的套件資訊，不寫死。 */
        @SuppressWarnings("deprecation")
        static String versionLabel(Context c) {
            try {
                android.content.pm.PackageInfo info = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
                long code = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode() : info.versionCode;
                return info.versionName + "（版本碼 " + code + "）";
            } catch (Exception e) {
                return "（無法取得版本）";
            }
        }
    }
}
