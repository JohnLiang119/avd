package com.mattpocock.avd;

import android.content.Intent;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * 即時鏡頭（OpenSpec live-camera-tv）的前端入口：開啟 {@link LiveCameraActivity}，
 * 畫面關閉後回傳本次存好的錄影檔數（前端據此重新整理錄影檔清單）。
 */
@CapacitorPlugin(name = "LiveCamera")
public class LiveCameraPlugin extends Plugin {

    @PluginMethod
    public void open(PluginCall call) {
        Intent intent = new Intent(getContext(), LiveCameraActivity.class);
        String tvHost = call.getString("tvHost");
        if (tvHost != null && !tvHost.trim().isEmpty()) intent.putExtra(LiveCameraActivity.EXTRA_TV_HOST, tvHost.trim());
        startActivityForResult(call, intent, "onLiveCameraClosed");
    }

    @ActivityCallback
    private void onLiveCameraClosed(PluginCall call, ActivityResult result) {
        if (call == null) return;
        Intent data = result.getData();
        int saved = data == null ? 0 : data.getIntExtra(LiveCameraActivity.EXTRA_SAVED_COUNT, 0);
        JSObject ret = new JSObject();
        ret.put("savedCount", saved);
        call.resolve(ret);
    }
}
