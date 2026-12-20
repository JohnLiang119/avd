package com.mattpocock.avd;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.util.Log;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import org.json.JSONObject;

/**
 * 投螢幕（OpenSpec screen-mirror-hotspot）的前端介面：start（系統授權後開始）、stop、getStatus，
 * 狀態變化以 `mirrorStatus` 事件推送。投放本身在 {@link ScreenMirrorService}。
 */
@CapacitorPlugin(
        name = "ScreenMirror",
        permissions = {
                // 通知列的狀態與「停止」鈕；被拒時照常投放，只是少了通知
                @Permission(alias = "notifications", strings = {Manifest.permission.POST_NOTIFICATIONS}),
                // 擷取手機播放的聲音送到電視（screen-mirror-audio）；被拒時只投畫面
                @Permission(alias = "microphone", strings = {Manifest.permission.RECORD_AUDIO})
        }
)
public class ScreenMirrorPlugin extends Plugin implements ScreenMirrorService.StatusListener {

    private static final String TAG = "ScreenMirrorPlugin";

    @Override
    public void load() {
        super.load();
        ScreenMirrorService.setStatusListener(this);
        // 上次投螢幕中 App 被強制關閉：手機音量可能還停在 0（screen-mirror-av-sync D5）
        ScreenMirrorService.restoreVolumeIfIdle(getContext());
    }

    @Override
    protected void handleOnDestroy() {
        ScreenMirrorService.setStatusListener(null);
        super.handleOnDestroy();
    }

    @Override
    public void onMirrorStatus(JSONObject status) {
        try {
            notifyListeners("mirrorStatus", JSObject.fromJSONObject(status));
        } catch (Exception e) {
            Log.w(TAG, "無法轉送投螢幕狀態", e);
        }
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        try {
            call.resolve(JSObject.fromJSONObject(ScreenMirrorService.currentStatus()));
        } catch (Exception e) {
            call.reject("無法取得狀態: " + e.getMessage());
        }
    }

    @PluginMethod
    public void start(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && getPermissionState("notifications") != PermissionState.GRANTED) {
            requestPermissionForAlias("notifications", call, "notificationPermissionResult");
            return;
        }
        requestMicrophone(call);
    }

    @PermissionCallback
    private void notificationPermissionResult(PluginCall call) {
        requestMicrophone(call); // 不論是否允許通知都繼續
    }

    /** Android 10 起才能擷取其他 App 的聲音；先要錄音權限，再要螢幕擷取（服務啟動時就要決定前景服務類型）。 */
    private void requestMicrophone(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && getPermissionState("microphone") != PermissionState.GRANTED) {
            requestPermissionForAlias("microphone", call, "microphonePermissionResult");
            return;
        }
        requestCapture(call);
    }

    @PermissionCallback
    private void microphonePermissionResult(PluginCall call) {
        requestCapture(call); // 被拒時照常投畫面，電視無聲
    }

    private void requestCapture(PluginCall call) {
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getContext()
                    .getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                call.reject("這支手機不支援螢幕擷取", "UNSUPPORTED");
                return;
            }
            Intent consent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // 固定分享整個螢幕：切到其他 App 看影片時才會繼續投（單一 App 分享在切走後就停）
                consent = mpm.createScreenCaptureIntent(
                        android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay());
            } else {
                consent = mpm.createScreenCaptureIntent();
            }
            startActivityForResult(call, consent, "captureResult");
        } catch (Exception e) {
            Log.e(TAG, "無法開啟螢幕擷取授權", e);
            call.reject("無法開始投螢幕: " + e.getMessage());
        }
    }

    @ActivityCallback
    private void captureResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        Intent data = result == null ? null : result.getData();
        if (result == null || result.getResultCode() != Activity.RESULT_OK || data == null) {
            call.reject("未允許螢幕擷取", "DENIED");
            return;
        }
        String tvHost = call.getString("tvHost");
        try {
            Boolean mute = call.getBoolean("mutePhone", true);
            Boolean dim = call.getBoolean("dimPhone", false);
            ScreenMirrorService.start(getContext(), result.getResultCode(), data,
                    tvHost == null || tvHost.trim().isEmpty() ? null : tvHost.trim(), mute == null || mute,
                    dim != null && dim);
            JSObject ret = new JSObject();
            ret.put("started", true);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "無法啟動投螢幕服務", e);
            call.reject("無法開始投螢幕: " + e.getMessage());
        }
    }

    /** 投放中切換「投螢幕時手機靜音」。 */
    @PluginMethod
    public void setMutePhone(PluginCall call) {
        Boolean mute = call.getBoolean("mute", true);
        ScreenMirrorService.setMutePhone(getContext(), mute == null || mute);
        call.resolve();
    }

    /**
     * 投放中切換「投螢幕時手機調暗」（screen-mirror-dim）。要調暗但沒有「修改系統設定」權限時，
     * 開啟系統的授權頁面並回傳 needsPermission；授權後回到 AVD 時自動調暗（handleOnResume）。
     */
    @PluginMethod
    public void setDimPhone(PluginCall call) {
        Boolean dim = call.getBoolean("dim", false);
        boolean want = dim != null && dim;
        ScreenMirrorService.setDimPhone(getContext(), want);
        JSObject ret = new JSObject();
        boolean needs = want && !PhoneDimmer.canWriteSettings(getContext());
        ret.put("needsPermission", needs);
        if (needs) openWriteSettings();
        call.resolve(ret);
    }

    /** 開啟「修改系統設定」授權頁面（直接定位到 AVD）。 */
    @PluginMethod
    public void requestDimPermission(PluginCall call) {
        openWriteSettings();
        call.resolve();
    }

    private void openWriteSettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    android.net.Uri.parse("package:" + getContext().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Exception e) {
            Log.w(TAG, "無法開啟修改系統設定頁面", e);
        }
    }

    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        // 從「修改系統設定」授權頁回來：依目前設定重試調暗
        ScreenMirrorService.setDimPhone(getContext(), null);
    }

    @PluginMethod
    public void stop(PluginCall call) {
        ScreenMirrorService.stop(getContext());
        call.resolve();
    }
}
