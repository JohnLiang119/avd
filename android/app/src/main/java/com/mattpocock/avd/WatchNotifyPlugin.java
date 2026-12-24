package com.mattpocock.avd;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

/**
 * 手錶通知的前端介面（OpenSpec watch-notify）。設定由原生端持有，前端每次開設定都經這裡讀。
 */
@CapacitorPlugin(
        name = "WatchNotify",
        permissions = {
                // API 33 起為執行期權限；沒有權限時通知一律略過，測試通知會先要求
                @Permission(alias = "notifications", strings = {Manifest.permission.POST_NOTIFICATIONS})
        }
)
public class WatchNotifyPlugin extends Plugin {

    @Override
    public void load() {
        super.load();
        // 強制停止會清掉鬧鐘：每次 App 啟動都依設定重新登錄
        WatchNotify.reschedule(getContext());
    }

    @PluginMethod
    public void getSettings(PluginCall call) {
        call.resolve(settings(getContext()));
    }

    /** 只更新有給的欄位：四個分類、總開關、電視位址。 */
    @PluginMethod
    public void setSettings(PluginCall call) {
        Context context = getContext();
        SharedPreferences.Editor editor = WatchNotify.prefs(context).edit();
        Boolean enabled = call.getBoolean(WatchNotify.KEY_ENABLED);
        if (enabled != null) editor.putBoolean(WatchNotify.KEY_ENABLED, enabled);
        for (String category : WatchNotify.CATEGORIES) {
            Boolean v = call.getBoolean(category);
            if (v != null) editor.putBoolean(category, v);
        }
        editor.apply();
        if (call.getData().has(WatchNotify.KEY_TV_HOST)) {
            WatchNotify.setTvHost(context, call.getString(WatchNotify.KEY_TV_HOST, ""));
        }
        WatchNotify.reschedule(context);
        call.resolve(settings(context));
    }

    /** 前端事件（下載、新片）：依開關發一則。 */
    @PluginMethod
    public void post(PluginCall call) {
        String category = call.getString("category", WatchNotify.CAT_DOWNLOAD);
        String title = call.getString("title", "");
        String text = call.getString("text", "");
        JSObject r = new JSObject();
        r.put("posted", WatchNotify.post(getContext(), category, title, text));
        call.resolve(r);
    }

    /** 發一則測試通知（不看開關）；有電視位址時順便問一次電視。 */
    @PluginMethod
    public void test(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(getContext(), Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissionForAlias("notifications", call, "notificationPermissionResult");
            return;
        }
        runTest(call);
    }

    @PermissionCallback
    private void notificationPermissionResult(PluginCall call) {
        runTest(call);
    }

    private void runTest(final PluginCall call) {
        final Context context = getContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean posted = WatchNotify.show(context, "AVD 手錶通知測試", "看到這則，表示手錶收得到 AVD 的通知");
                String tv = WatchNotify.checkTvOnce(context);
                JSObject r = new JSObject();
                r.put("posted", posted);
                if (tv != null) r.put("tv", tv);
                r.put("settings", settings(context));
                call.resolve(r);
            }
        }, "avd-watch-test").start();
    }

    private static JSObject settings(Context context) {
        SharedPreferences p = WatchNotify.prefs(context);
        JSObject o = new JSObject();
        o.put(WatchNotify.KEY_ENABLED, p.getBoolean(WatchNotify.KEY_ENABLED, true));
        for (String category : WatchNotify.CATEGORIES) o.put(category, p.getBoolean(category, true));
        o.put(WatchNotify.KEY_TV_HOST, p.getString(WatchNotify.KEY_TV_HOST, ""));
        o.put(WatchNotify.KEY_TV_CHECK, p.getString(WatchNotify.KEY_TV_CHECK, ""));
        o.put("notificationsAllowed", WatchNotify.notificationsAllowed(context));
        return o;
    }
}
