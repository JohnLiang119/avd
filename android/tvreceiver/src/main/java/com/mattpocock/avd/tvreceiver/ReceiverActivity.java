package com.mattpocock.avd.tvreceiver;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mattpocock.avd.camstream.CamStream;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

/**
 * 電視上的全螢幕畫面（OpenSpec live-camera-hotspot）。
 *
 * 有手機連線時只顯示鏡頭畫面（錄影中左上角小紅點；右上角留給記憶體浮窗）；手機結束或斷線時關閉，電視回到原本的畫面。
 * 從應用程式清單直接開啟、尚未連線時顯示等待畫面與這台電視的位址；記憶體浮窗未授權時另顯示授權指令。
 */
public class ReceiverActivity extends Activity implements ReceiverSession.Listener {

    static final String EXTRA_STREAM = "stream";

    private final Handler main = new Handler(Looper.getMainLooper());

    private TextureView textureView;
    private LinearLayout waiting;
    private TextView waitingStatus;
    private TextView overlayHint;
    private View dot;

    private Surface surface;
    private ReceiverSession session;
    private ReceiverSession.Format format;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(buildLayout());
        ReceiverService.start(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        bindSession();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateOverlayHint();
        bindSession();
    }

    /** 記憶體浮窗未授權時顯示 adb 指令（電視沒有「顯示在其他應用程式上層」設定頁；tv-memory-monitor D6）。 */
    private void updateOverlayHint() {
        boolean granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        overlayHint.setVisibility(granted ? View.GONE : View.VISIBLE);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 使用者在電視上按返回或回主畫面：結束這次連線，手機會改回顯示在手機上
        if (!isChangingConfigurations()) {
            ReceiverSession s = session;
            unbindSession();
            if (s != null) s.close("電視端已離開");
            finish();
        }
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        textureView = new TextureView(this);
        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                surface = new Surface(st);
                applyTransform();
                ReceiverSession s = session;
                if (s != null) s.setSurface(surface);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                applyTransform();
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                ReceiverSession s = session;
                if (s != null) s.setSurface(null);
                if (surface != null) surface.release();
                surface = null;
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
            }
        });
        root.addView(textureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        waiting = new LinearLayout(this);
        waiting.setOrientation(LinearLayout.VERTICAL);
        waiting.setGravity(Gravity.CENTER);
        waiting.addView(text("AVD 鏡頭接收", 40, Color.WHITE));
        waitingStatus = text("等待手機連線…", 26, 0xFFFDE68A);
        waiting.addView(waitingStatus);
        waiting.addView(text("在手機的 AVD 按「鏡頭」或「投螢幕」，會自動連到這台電視", 22, 0xFFCBD5E1));
        waiting.addView(text("這台電視：" + localAddress() + "（" + CamStream.PORT + " 埠）", 20, 0xFF94A3B8));
        HardwareDecoder dec = HardwareDecoder.get();
        waiting.addView(text("解碼器：" + (dec.name.isEmpty() ? "找不到硬體解碼器" : dec.name)
                + (dec.maxDecode.isEmpty() ? "" : "，最大 " + dec.maxDecode), 18, 0xFF94A3B8));
        waiting.addView(text("按返回鍵離開；之後在背景待命，手機一連就會自動開啟", 18, 0xFF64748B));
        // 版號（screen-mirror-av-sync D6）：等待畫面在串流播放時本來就隱藏
        waiting.addView(text("v" + ReceiverService.BuildConfigHolder.versionLabel(this), 16, 0xFF64748B));
        overlayHint = text("記憶體浮窗未授權，請執行：\nadb shell appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow",
                18, 0xFFFCA5A5);
        overlayHint.setVisibility(View.GONE);
        waiting.addView(overlayHint);
        root.addView(waiting, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dot = new View(this);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xFFEF4444);
        dot.setBackground(circle);
        dot.setVisibility(View.GONE);
        // 右上角是記憶體浮窗的位置，錄影紅點放左上角以免重疊（tv-memory-monitor D5）
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP | Gravity.START);
        lp.setMargins(dp(24), dp(24), dp(24), dp(24));
        root.addView(dot, lp);
        return root;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private static String localAddress() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return "（未連網）";
    }

    // ---- 連線 ----

    private void bindSession() {
        ReceiverSession s = ReceiverService.current();
        if (s == session) return;
        unbindSession();
        session = s;
        format = null;
        if (s == null) {
            showWaiting("等待手機連線…");
            return;
        }
        showWaiting("手機已連上，準備畫面…");
        s.setListener(this);
        if (surface != null) s.setSurface(surface);
    }

    private void unbindSession() {
        ReceiverSession s = session;
        session = null;
        if (s != null) {
            s.setListener(null);
            s.setSurface(null);
        }
    }

    private void showWaiting(String status) {
        waitingStatus.setText(status);
        waiting.setVisibility(View.VISIBLE);
        dot.setVisibility(View.GONE);
    }

    // ---- ReceiverSession.Listener（在背景執行緒呼叫，轉回主執行緒）----

    @Override
    public void onFormat(ReceiverSession.Format f) {
        main.post(() -> {
            format = f;
            applyTransform();
        });
    }

    @Override
    public void onRecording(boolean recording) {
        main.post(() -> dot.setVisibility(recording && waiting.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE));
    }

    @Override
    public void onFirstFrame() {
        main.post(() -> {
            waiting.setVisibility(View.GONE);
        });
    }

    @Override
    public void onEnded(String reason) {
        main.post(() -> {
            if (session == null || !session.isClosed()) return;
            unbindSession();
            ReceiverSession next = ReceiverService.current();
            if (next != null) {
                bindSession();
                return;
            }
            boolean openedForStream = getIntent() != null && getIntent().getBooleanExtra(EXTRA_STREAM, false);
            if (openedForStream) {
                finish(); // 回到電視原本的畫面
            } else {
                showWaiting("手機已結束（" + reason + "），等待下一次連線…");
            }
        });
    }

    /** 以中心縮放成「轉向後剛好放進螢幕」的大小，再以中心旋轉；前鏡頭左右鏡像（design.md D4）。 */
    private void applyTransform() {
        ReceiverSession.Format f = format;
        int vw = textureView.getWidth(), vh = textureView.getHeight();
        if (f == null || vw == 0 || vh == 0) return;
        float[] size = CamStream.fitBeforeRotation(f.width, f.height, f.rotation, vw, vh);
        Matrix m = new Matrix();
        float cx = vw / 2f, cy = vh / 2f;
        m.setScale(size[0] / vw, size[1] / vh, cx, cy);
        m.postRotate(f.rotation, cx, cy);
        if (f.mirror) m.postScale(-1f, 1f, cx, cy);
        textureView.setTransform(m);
    }
}
