package com.mattpocock.primekey;

import android.accessibilityservice.AccessibilityService;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

/**
 * 遙控器 Prime Video 鍵（keyCode 191）：單按開 SmartTube、雙按開 HGTV（OpenSpec tv-prime-key）。
 *
 * 系統原本由 com.xiaomi.android.tvsetup.partnercustomizer 接這個鍵去開已停用的 Amazon Prime Video；
 * 無障礙服務的按鍵過濾在它之前，這裡把 191 的按下、長按重複、放開全部吃掉，系統就不會再開 Amazon。
 * 其他按鍵一律放行。不讀取畫面內容、不收無障礙事件。
 */
public class PrimeKeyService extends AccessibilityService {

    static final String TAG = "PrimeKey";
    /** Prime Video 鍵（小米遙控器；KeyEvent.KEYCODE_BUTTON_4 的數值）。 */
    static final int KEYCODE_PRIME = 191;
    /** 第一次放開後等第二下的時間；在這之內再按一次算雙按。 */
    static final long DOUBLE_PRESS_MS = 300;

    static final String SINGLE_NAME = "SmartTube";
    static final String SINGLE_PACKAGE = "org.smarttube.stable";
    static final String SINGLE_ACTIVITY = "com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity";

    static final String DOUBLE_NAME = "HGTV";
    static final String DOUBLE_PACKAGE = "com.hgtv.star";
    static final String DOUBLE_ACTIVITY = "com.hgtv.star.LaunchActivity";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final PressCounter counter = new PressCounter();
    private final Runnable decide = this::onWaitElapsed;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        Log.i(TAG, "Prime 鍵對應已啟用：單按 → " + SINGLE_NAME + "，雙按 → " + DOUBLE_NAME
                + "（等待 " + DOUBLE_PRESS_MS + " ms）");
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KEYCODE_PRIME) return false;
        // 按下與長按重複只吃掉；放開才計數（被取消的放開不算）
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onPrimeReleased();
        return true;
    }

    private void onPrimeReleased() {
        main.removeCallbacks(decide);
        if (counter.onRelease() == PressCounter.DOUBLE) {
            // 排到下一輪再啟動：onKeyEvent 立刻回傳，系統不必等
            main.post(() -> launch(DOUBLE_NAME, DOUBLE_PACKAGE, DOUBLE_ACTIVITY, "雙按"));
        } else {
            main.postDelayed(decide, DOUBLE_PRESS_MS);
        }
    }

    private void onWaitElapsed() {
        if (counter.onTimeout() == PressCounter.SINGLE) launch(SINGLE_NAME, SINGLE_PACKAGE, SINGLE_ACTIVITY, "單按");
    }

    /**
     * 與電視桌面相同的啟動方式（D3）：App 已在執行且是從桌面開的，會直接回到前景。
     * 指定的 Activity 找不到時改用該套件的桌面啟動方式；都沒有（沒裝或被停用）則顯示 Toast，不崩潰。
     */
    private void launch(String name, String pkg, String activity, String how) {
        Intent intent = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(new ComponentName(pkg, activity))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (start(intent)) {
            Log.i(TAG, how + " → 開啟 " + name + "（" + pkg + "/" + activity + "）");
            return;
        }
        Intent fallback = packageLaunchIntent(pkg);
        if (fallback != null && start(fallback)) {
            Log.i(TAG, how + " → 開啟 " + name + "（找不到 " + activity + "，改用套件的啟動方式）");
            return;
        }
        Log.w(TAG, how + " → 找不到 App：" + name + "（" + pkg + "）");
        Toast.makeText(this, "找不到 App：" + name + "（" + pkg + "）", Toast.LENGTH_LONG).show();
    }

    private boolean start(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    private Intent packageLaunchIntent(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLaunchIntentForPackage(pkg);
            if (i != null) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            return i;
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // 不訂閱任何無障礙事件（accessibility_service_config.xml 沒有 accessibilityEventTypes）
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        main.removeCallbacks(decide);
        counter.reset();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
