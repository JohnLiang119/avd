package com.mattpocock.avd;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.util.Log;

import androidx.activity.result.ActivityResult;
import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import org.json.JSONObject;

/**
 * 螢幕錄影的前端介面：start（開系統授權視窗後開始錄）、stop、getStatus，
 * 狀態變化以 `recordStatus` 事件推送。錄影本身在 {@link ScreenRecordService}。
 */
@CapacitorPlugin(
        name = "ScreenRecord",
        permissions = {
                // 通知列的計時與「停止」鈕。API 33 起為執行期權限；被拒時錄影照常，
                // 只是少了通知，仍可從 AVD 主畫面或系統的螢幕分享提示停止。
                @Permission(alias = "notifications", strings = {Manifest.permission.POST_NOTIFICATIONS}),
                // 錄麥克風聲音（design.md D8）。只有使用者在偏好設定開啟時才請求；被拒時
                // 這一次照常錄畫面，並回報 audio=false 讓前端提示。
                @Permission(alias = "microphone", strings = {Manifest.permission.RECORD_AUDIO})
        }
)
public class ScreenRecordPlugin extends Plugin implements ScreenRecordManager.Listener {

    private static final String TAG = "ScreenRecordPlugin";

    @Override
    public void load() {
        super.load();
        ScreenRecordManager.get().addListener(this);
        // 上次錄影若被中斷，媒體音量可能還停在「錄製時靜音」的 0：沒有進行中的錄影就還原
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !ScreenRecordManager.get().isActive()) {
            InternalAudio.restoreMute(getContext());
        }
    }

    @Override
    protected void handleOnDestroy() {
        ScreenRecordManager.get().removeListener(this);
        super.handleOnDestroy();
    }

    @Override
    public void onRecordStatus(JSONObject status) {
        try {
            notifyListeners("recordStatus", JSObject.fromJSONObject(status));
        } catch (Exception e) {
            Log.w(TAG, "無法轉送錄影狀態", e);
        }
    }

    @Override
    public void onRecordPreview(String dataUrl) {
        JSObject o = new JSObject();
        o.put("image", dataUrl);
        notifyListeners("recordPreview", o);
    }

    /** 畫面可見時開啟預覽、退到背景時關閉，省下不必要的縮圖擷取。 */
    @PluginMethod
    public void setPreview(PluginCall call) {
        ScreenRecordManager.get().setPreviewEnabled(Boolean.TRUE.equals(call.getBoolean("enabled", true)));
        call.resolve();
    }

    /** 使用者在預覽圖上點一下：x、y 為 0..1 的相對位置，轉成虛擬螢幕網頁的觸控。 */
    @PluginMethod
    public void tapPreview(PluginCall call) {
        Double x = call.getDouble("x");
        Double y = call.getDouble("y");
        if (x == null || y == null || x.isNaN() || y.isNaN()) {
            call.reject("缺少座標");
            return;
        }
        JSObject ret = new JSObject();
        ret.put("sent", WebRecordService.tap(x.floatValue(), y.floatValue()));
        call.resolve(ret);
    }

    /** 已錄好的影片清單（新到舊）。 */
    @PluginMethod
    public void listRecordings(PluginCall call) {
        try {
            JSObject ret = new JSObject();
            ret.put("items", RecordingLibrary.list(getContext()));
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("無法讀取錄影清單: " + e.getMessage());
        }
    }

    /** 用手機的影片播放器開啟錄影檔。 */
    @PluginMethod
    public void playRecording(PluginCall call) {
        try {
            RecordingLibrary.play(getContext(), call.getString("id"));
            call.resolve();
        } catch (android.content.ActivityNotFoundException e) {
            call.reject("手機上沒有可播放影片的 App");
        } catch (Exception e) {
            call.reject("無法播放: " + e.getMessage());
        }
    }

    @PluginMethod
    public void deleteRecording(PluginCall call) {
        try {
            if (RecordingLibrary.delete(getContext(), call.getString("id"))) {
                call.resolve();
            } else {
                call.reject("無法刪除這個檔案，請到相簿或檔案管理員刪除", "DELETE_FAILED");
            }
        } catch (Exception e) {
            call.reject("無法刪除: " + e.getMessage());
        }
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        try {
            call.resolve(JSObject.fromJSONObject(ScreenRecordManager.get().statusJson()));
        } catch (Exception e) {
            call.reject("無法取得錄影狀態: " + e.getMessage());
        }
    }

    /**
     * 錄網頁影片（design.md D9）：在背景的虛擬螢幕開啟網頁、自動錄影並播放，播完自動停止存檔，不占用真實螢幕。
     * 參數：url（必填，http／https）、maxDurationSec、audio。權限流程與 start 相同。
     */
    @PluginMethod
    public void recordWeb(PluginCall call) {
        if (!ScreenRecordProfile.isHttpUrl(call.getString("url"))) {
            call.reject("網址必須以 http:// 或 https:// 開頭", "INVALID_URL");
            return;
        }
        start(call);
    }

    @PluginMethod
    public void start(PluginCall call) {
        if (ScreenRecordManager.get().isActive()) {
            call.reject("已經在錄影", "ALREADY_RECORDING");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(getContext(), Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissionForAlias("notifications", call, "notificationPermissionResult");
            return;
        }
        requestMicrophoneIfNeeded(call);
    }

    @PermissionCallback
    private void notificationPermissionResult(PluginCall call) {
        // 不論是否授予都繼續：通知只是輔助（見上方 @Permission 說明）
        requestMicrophoneIfNeeded(call);
    }

    private boolean microphoneGranted() {
        return ContextCompat.checkSelfPermission(getContext(), Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 前端要求的聲音來源：off／mic／internal；沒給 audioMode 時沿用舊的 audio 布林（＝mic）。 */
    private static String requestedAudioMode(PluginCall call) {
        String mode = call.getString("audioMode");
        if ("mic".equals(mode) || "internal".equals(mode) || "off".equals(mode)) return mode;
        return Boolean.TRUE.equals(call.getBoolean("audio", false)) ? "mic" : "off";
    }

    /** 實際會用的聲音來源：沒有麥克風權限、或手機不支援內部音訊（API 29 以前）就降為 off。 */
    private String effectiveAudioMode(PluginCall call) {
        String mode = requestedAudioMode(call);
        if ("off".equals(mode) || !microphoneGranted()) return "off";
        if ("internal".equals(mode) && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "off";
        return mode;
    }

    private JSObject audioResult(PluginCall call, String mode) {
        JSObject ret = new JSObject();
        ret.put("audio", !"off".equals(mode));
        ret.put("audioMode", mode);
        ret.put("muted", "internal".equals(mode) && Boolean.TRUE.equals(call.getBoolean("mute", false)));
        return ret;
    }

    private void requestMicrophoneIfNeeded(PluginCall call) {
        if (!"off".equals(requestedAudioMode(call)) && !microphoneGranted()) {
            requestPermissionForAlias("microphone", call, "microphonePermissionResult");
            return;
        }
        requestCapture(call);
    }

    @PermissionCallback
    private void microphonePermissionResult(PluginCall call) {
        // 被拒也繼續：這次只錄畫面，captureResult 會以 audio=false 回報
        requestCapture(call);
    }

    private void launchWebRecorder(PluginCall call, int resultCode, Intent projectionData) {
        String mode = effectiveAudioMode(call);
        // 內部音訊需要投影授權；沒拿到就退回不錄聲音
        if ("internal".equals(mode) && projectionData == null) mode = "off";
        boolean mute = "internal".equals(mode) && Boolean.TRUE.equals(call.getBoolean("mute", false));
        WebRecordService.start(getContext(), call.getString("url").trim(),
                ScreenRecordProfile.webMaxDurationSec(call.getInt("maxDurationSec", 0)), mode, mute,
                mute && Boolean.TRUE.equals(call.getBoolean("lockVolume", false)),
                Math.max(0, call.getInt("startAtSec", 0)), resultCode, projectionData);
        // 實際開始與否由 recordStatus 事件通知；回報這次實際的聲音來源
        JSObject ret = audioResult(call, mode);
        ret.put("muted", mute);
        call.resolve(ret);
    }

    private void requestCapture(PluginCall call) {
        if (call.getString("url") != null && !"internal".equals(effectiveAudioMode(call))) {
            launchWebRecorder(call, Activity.RESULT_CANCELED, null);
            return;
        }
        try {
            MediaProjectionManager mpm = (MediaProjectionManager) getContext()
                    .getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (mpm == null) {
                call.reject("這支手機不支援螢幕錄影", "UNSUPPORTED");
                return;
            }
            Intent consent;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Android 14 起授權視窗預設是「分享單一應用程式的畫面」：對螢幕錄影與內部音訊都不對
                // （選單一 App 後，那個 App 關掉投影就停）。固定為整個螢幕，視窗也就不再有範圍選項。
                consent = mpm.createScreenCaptureIntent(
                        android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay());
            } else {
                consent = mpm.createScreenCaptureIntent();
            }
            startActivityForResult(call, consent, "captureResult");
        } catch (Exception e) {
            Log.e(TAG, "無法開啟螢幕擷取授權", e);
            call.reject("無法開始錄影: " + e.getMessage());
        }
    }

    @ActivityCallback
    private void captureResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        Intent data = result == null ? null : result.getData();
        if (result == null || result.getResultCode() != Activity.RESULT_OK || data == null) {
            call.reject("已取消", "CANCELLED");
            return;
        }
        if (call.getString("url") != null) {
            // 網頁錄影＋內部音訊：這次授權只用來擷取播放聲音
            launchWebRecorder(call, result.getResultCode(), data);
            return;
        }
        // 時間控制參數（前端設定）：時長上限秒數（0＝不限）與開始倒數秒數；原生端再夾一次範圍
        int maxDurationSec = ScreenRecordProfile.clampMaxDurationSec(call.getInt("maxDurationSec", 0));
        int delaySec = ScreenRecordProfile.clampDelaySec(call.getInt("delaySec", 0));
        // 要求錄音且麥克風權限已授予才錄；否則這次只錄畫面
        String mode = effectiveAudioMode(call);
        boolean mute = "internal".equals(mode) && Boolean.TRUE.equals(call.getBoolean("mute", false));
        ScreenRecordService.start(getContext(), result.getResultCode(), data, maxDurationSec, delaySec, mode, mute,
                mute && Boolean.TRUE.equals(call.getBoolean("lockVolume", false)));
        // 實際開始與否由 recordStatus 事件通知；這裡只表示授權已交給錄影服務，並回報實際的聲音來源
        JSObject ret = audioResult(call, mode);
        ret.put("muted", mute);
        call.resolve(ret);
    }

    @PluginMethod
    public void stop(PluginCall call) {
        // 兩種錄影只會有一種在進行；對沒在進行的那個送出停止是無害的
        ScreenRecordService.stop(getContext());
        WebRecordService.stop(getContext());
        call.resolve();
    }
}
