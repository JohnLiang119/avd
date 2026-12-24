package com.mattpocock.avd;

import android.content.Context;
import android.os.Build;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 背景自動更新的設定（OpenSpec app-auto-update D2）。開關由原生端持有：檢查在 WebView 之外執行。
 */
@CapacitorPlugin(name = "AppUpdate")
public class AppUpdatePlugin extends Plugin {

    @Override
    public void load() {
        super.load();
        // 強制停止會清掉排程：每次 App 啟動都依開關重新登錄
        AppUpdate.schedule(getContext());
    }

    @PluginMethod
    public void getSettings(PluginCall call) {
        call.resolve(settings(getContext()));
    }

    @PluginMethod
    public void setSettings(PluginCall call) {
        Context context = getContext();
        Boolean auto = call.getBoolean(AppUpdate.KEY_AUTO_UPDATE);
        if (auto != null) AppUpdate.prefs(context).edit().putBoolean(AppUpdate.KEY_AUTO_UPDATE, auto).apply();
        AppUpdate.schedule(context);
        call.resolve(settings(context));
    }

    private static JSObject settings(Context context) {
        JSObject o = new JSObject();
        o.put(AppUpdate.KEY_AUTO_UPDATE, AppUpdate.autoUpdateEnabled(context));
        o.put(AppUpdate.KEY_LAST_CHECK, AppUpdate.prefs(context).getString(AppUpdate.KEY_LAST_CHECK, ""));
        o.put("silentSupported", Build.VERSION.SDK_INT >= 31);
        return o;
    }
}
