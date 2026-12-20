package com.mattpocock.avd;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

/**
 * 投螢幕時手機調暗（OpenSpec screen-mirror-dim）：把手機亮度調到最低並保持螢幕不自動關閉，結束時還原。
 *
 * <ul>
 *   <li>需要「修改系統設定」權限（WRITE_SETTINGS）；沒有時不做事，由呼叫端提示使用者。</li>
 *   <li>原亮度與亮度模式存在 SharedPreferences：服務被殺時，App 下次啟動據此還原。</li>
 *   <li>只在目前亮度仍是我們設的值時還原；使用者自己調過就不蓋回，這次投放也不再自動調暗。</li>
 *   <li>螢幕不能關：關了手機就不再產生畫面，影片 App 也會暫停，電視跟著停。</li>
 * </ul>
 */
final class PhoneDimmer {

    private static final String TAG = "ScreenMirror";
    private static final String PREFS = "screen_mirror";
    private static final String KEY_BRIGHTNESS = "savedBrightness";
    private static final String KEY_MODE = "savedBrightnessMode";
    /** 調暗用的亮度值（Settings.System.SCREEN_BRIGHTNESS 的最低可用值）。 */
    static final int DIM_BRIGHTNESS = 1;

    private final Context context;
    private PowerManager.WakeLock wakeLock;
    private boolean dimmed;
    private boolean userOverrode;

    PhoneDimmer(Context context) {
        this.context = context.getApplicationContext();
    }

    static boolean canWriteSettings(Context c) {
        return Settings.System.canWrite(c);
    }

    boolean isDimmed() {
        return dimmed;
    }

    /** 新的一次投放，或使用者明確要調暗（切換開關）：清掉「使用者自己調過亮度」的紀錄。 */
    void reset() {
        userOverrode = false;
    }

    /** 調暗；沒有權限、使用者已自己調過亮度或已調暗時不動。回傳目前是否為調暗狀態。 */
    boolean dim() {
        if (dimmed || userOverrode || !canWriteSettings(context)) return dimmed;
        try {
            android.content.ContentResolver cr = context.getContentResolver();
            int brightness = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
            int mode = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            if (brightness >= 0 && !prefs().contains(KEY_BRIGHTNESS)) {
                prefs().edit().putInt(KEY_BRIGHTNESS, brightness).putInt(KEY_MODE, mode).commit(); // 被殺前就要寫進去
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, DIM_BRIGHTNESS);
            acquireWakeLock();
            dimmed = true;
            Log.i(TAG, "投螢幕時手機調暗（原亮度 " + brightness + "，自動亮度=" + (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) + "）");
        } catch (Exception e) {
            Log.w(TAG, "無法調暗手機", e);
        }
        return dimmed;
    }

    /** 還原亮度並放開螢幕常亮（電視斷線、關閉開關或結束）。 */
    void undim() {
        releaseWakeLock();
        if (!dimmed) return;
        dimmed = false;
        if (restoreSaved(context)) userOverrode = true;
    }

    /**
     * 還原調暗前的亮度：只在目前亮度仍是 {@link #DIM_BRIGHTNESS} 時還原（亮度與模式）；使用者已自己調過就不動。
     * 回傳 true 表示使用者自己調過亮度。
     */
    static boolean restoreSaved(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int saved = p.getInt(KEY_BRIGHTNESS, -1);
        int savedMode = p.getInt(KEY_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        if (saved < 0) return false;
        if (!canWriteSettings(context)) return false; // 權限被收回：留著紀錄，之後再試
        p.edit().remove(KEY_BRIGHTNESS).remove(KEY_MODE).commit();
        try {
            android.content.ContentResolver cr = context.getContentResolver();
            int current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
            int mode = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            if (current != DIM_BRIGHTNESS || mode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                Log.i(TAG, "手機亮度已被使用者調整（" + current + "），不還原");
                return true;
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, saved);
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, savedMode);
            Log.i(TAG, "手機亮度還原為 " + saved + (savedMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC ? "（自動亮度）" : ""));
        } catch (Exception e) {
            Log.w(TAG, "還原手機亮度失敗", e);
        }
        return false;
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 螢幕保持亮著（已是最低亮度）；螢幕關了投放就會停。 */
    @SuppressWarnings("deprecation")
    private void acquireWakeLock() {
        if (wakeLock != null) return;
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            wakeLock = pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "avd:screen-mirror-dim");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(6 * 60 * 60 * 1000L); // 最多 6 小時，避免意外一直亮著
        } catch (Exception e) {
            Log.w(TAG, "無法保持螢幕亮著", e);
            wakeLock = null;
        }
    }

    private void releaseWakeLock() {
        PowerManager.WakeLock w = wakeLock;
        wakeLock = null;
        if (w == null) return;
        try {
            if (w.isHeld()) w.release();
        } catch (Exception ignored) {
        }
    }
}
