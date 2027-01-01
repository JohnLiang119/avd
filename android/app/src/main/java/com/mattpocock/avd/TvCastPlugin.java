package com.mattpocock.avd;

import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Log;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * 投放到電視的前端介面：搜尋電視、開始投放、暫停／繼續／停止、查詢狀態。
 *
 * 外掛只做參數轉換與執行緒切換，投放本身由 {@link TvCastManager} 負責；
 * 畫面關掉（外掛銷毀）後投放仍持續，重新開啟時以 getState 取回狀態。
 */
@CapacitorPlugin(name = "TvCast")
public class TvCastPlugin extends Plugin implements TvCastManager.Listener {

    private static final String TAG = "TvCastPlugin";
    private static final int DEFAULT_DISCOVER_MS = 3000;
    private static final int MAX_DISCOVER_MS = 15000;
    /** 只接受 IPv4 位址；電視一定在區網內，不需要也不應該做名稱解析。 */
    private static final Pattern IPV4 = Pattern.compile(
            "^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");

    private final ExecutorService worker = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "tv-cast");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void load() {
        super.load();
        TvCastManager.get(getContext()).setListener(this);
        // 上次把轉好的影片寫回原檔時被中斷（App 被關閉）：補寫完（cast-audio-aac D4）
        worker.execute(() -> {
            try {
                CastAudioConverter.resumePendingReplace(getContext());
            } catch (Exception e) {
                Log.w(TAG, "補寫轉好的影片失敗", e);
            }
        });
    }

    @Override
    protected void handleOnDestroy() {
        TvCastManager.get(getContext()).clearListener(this);
        worker.shutdown();
        super.handleOnDestroy();
    }

    @Override
    public void onCastStatus(JSONObject status) {
        try {
            notifyListeners("castStatus", JSObject.fromJSONObject(status));
        } catch (Exception e) {
            Log.w(TAG, "無法轉送投放狀態", e);
        }
    }

    @PluginMethod
    public void discover(PluginCall call) {
        int timeout = call.getInt("timeoutMs", DEFAULT_DISCOVER_MS);
        int bounded = Math.max(500, Math.min(MAX_DISCOVER_MS, timeout));
        worker.execute(() -> {
            try {
                List<CastDiscovery.Device> devices = CastDiscovery.discover(getContext(), bounded);
                JSArray list = new JSArray();
                for (CastDiscovery.Device d : devices) {
                    JSObject o = new JSObject();
                    o.put("name", d.name);
                    o.put("host", d.host);
                    o.put("udn", d.udn == null ? "" : d.udn);
                    o.put("model", d.model == null ? "" : d.model);
                    list.put(o);
                }
                JSObject ret = new JSObject();
                ret.put("devices", list);
                call.resolve(ret);
            } catch (Exception e) {
                Log.e(TAG, "搜尋電視失敗", e);
                call.reject("搜尋電視失敗：" + e.getMessage(), "DISCOVER_FAILED", e);
            }
        });
    }

    @PluginMethod
    public void cast(PluginCall call) {
        String host = call.getString("host", "").trim();
        String uriText = call.getString("uri", "");
        if (!IPV4.matcher(host).matches()) {
            call.reject("電視位址格式不正確：" + host, "INVALID_HOST");
            return;
        }
        if (uriText.isEmpty()) {
            call.reject("缺少影片位置", "INVALID_URI");
            return;
        }
        Uri uri = Uri.parse(uriText);
        String scheme = uri.getScheme();
        if (!"content".equals(scheme) && !"file".equals(scheme)) {
            call.reject("只能投放手機上的檔案", "INVALID_URI");
            return;
        }
        String deviceName = call.getString("deviceName", host);
        String title = call.getString("title", "");
        String requestedMime = call.getString("mimeType", "");
        boolean audioOnly = Boolean.TRUE.equals(call.getBoolean("audioOnly", false));

        worker.execute(() -> {
            try {
                String mime = resolveMime(uri, requestedMime);
                TvCastManager.get(getContext()).cast(host, deviceName, uri, title, mime, audioOnly);
                call.resolve(JSObject.fromJSONObject(TvCastManager.get(getContext()).state()));
            } catch (TvCastManager.CastFailure e) {
                Log.w(TAG, "投放失敗（" + e.code + "）", e);
                call.reject(e.getMessage(), e.code, e);
            } catch (Exception e) {
                Log.e(TAG, "投放失敗", e);
                call.reject("投放失敗：" + e.getMessage(), "CAST_FAILED", e);
            }
        });
    }

    /** 取出並檢查呼叫帶來的影片位置；不合格時已拒絕呼叫並回 null。 */
    private static Uri mediaUriOf(PluginCall call) {
        String uriText = call.getString("uri", "");
        if (uriText.isEmpty()) {
            call.reject("缺少影片位置", "INVALID_URI");
            return null;
        }
        Uri uri = Uri.parse(uriText);
        String scheme = uri.getScheme();
        if (!"content".equals(scheme) && !"file".equals(scheme)) {
            call.reject("只能處理手機上的檔案", "INVALID_URI");
            return null;
        }
        return uri;
    }

    /**
     * 投放前檢查影片的聲音編碼（cast-audio-aac D2）：電視的 Cast 播放器不支援 E-AC-3／AC-3，投放後沒有聲音。
     * 讀不懂的檔案當作不需要轉換：檢查失敗不該擋住投放。
     */
    @PluginMethod
    public void probeAudio(PluginCall call) {
        Uri uri = mediaUriOf(call);
        if (uri == null) return;
        worker.execute(() -> {
            String codec = "";
            boolean needsConvert = false;
            String cachedUri = "";
            try {
                codec = CastAudioConverter.probe(getContext(), uri).audioCodec;
                needsConvert = Mp4Audio.needsAacForTv(codec);
                if (needsConvert) {
                    Uri cached = CastAudioConverter.cachedFor(getContext(), uri);
                    if (cached != null) cachedUri = cached.toString();
                }
            } catch (Exception e) {
                Log.d(TAG, "無法判斷聲音編碼，照常投放：" + e.getMessage());
            }
            JSObject ret = new JSObject();
            ret.put("codec", codec);
            ret.put("codecLabel", Mp4Audio.label(codec));
            ret.put("needsConvert", needsConvert);
            // 先前轉好、但無法取代原檔而留下的檔案：可以直接投放它，不必再轉
            ret.put("cachedUri", cachedUri);
            call.resolve(ret);
        });
    }

    /**
     * 把影片的聲音轉成 AAC（cast-audio-aac D3、D4）；完成後回傳要投放的位置。
     * 進度以 castConvertProgress 事件回報（phase：prepare、convert、save；percent：0–99，不明為 -1）。
     */
    @PluginMethod
    public void convertAudio(PluginCall call) {
        Uri uri = mediaUriOf(call);
        if (uri == null) return;
        worker.execute(() -> {
            try {
                CastAudioConverter.Result result = CastAudioConverter.convert(getContext(), uri, (phase, percent) -> {
                    JSObject progress = new JSObject();
                    progress.put("phase", phase);
                    progress.put("percent", percent);
                    notifyListeners("castConvertProgress", progress);
                });
                JSObject ret = new JSObject();
                ret.put("uri", result.uri.toString());
                ret.put("replaced", result.replaced);
                call.resolve(ret);
            } catch (CastAudioConverter.Failure e) {
                Log.w(TAG, "轉換聲音失敗（" + e.code + "）：" + e.getMessage());
                call.reject(e.getMessage(), e.code, e);
            } catch (Exception e) {
                Log.e(TAG, "轉換聲音失敗", e);
                call.reject("轉換失敗：" + e.getMessage(), "CONVERT_FAILED", e);
            }
        });
    }

    @PluginMethod
    public void cancelConvert(PluginCall call) {
        CastAudioConverter.cancel();
        call.resolve();
    }

    @PluginMethod
    public void pause(PluginCall call) {
        worker.execute(() -> {
            try {
                TvCastManager.get(getContext()).pause();
                call.resolve();
            } catch (Exception e) {
                call.reject(e.getMessage(), "CONTROL_FAILED", e);
            }
        });
    }

    @PluginMethod
    public void resume(PluginCall call) {
        worker.execute(() -> {
            try {
                TvCastManager.get(getContext()).resume();
                call.resolve();
            } catch (Exception e) {
                call.reject(e.getMessage(), "CONTROL_FAILED", e);
            }
        });
    }

    /** 調整電視音量：level 為 0–1；或以 muted 切換靜音（兩者擇一，皆給時都套用）。 */
    @PluginMethod
    public void setVolume(PluginCall call) {
        Double level = call.getDouble("level");
        Boolean mute = call.getBoolean("muted");
        if (level == null && mute == null) {
            call.reject("缺少音量", "INVALID_VOLUME");
            return;
        }
        if (level != null && (level.isNaN() || level.isInfinite())) {
            call.reject("音量不正確", "INVALID_VOLUME");
            return;
        }
        worker.execute(() -> {
            try {
                TvCastManager m = TvCastManager.get(getContext());
                if (level != null) m.setVolume(level);
                if (mute != null) m.setMuted(mute);
                call.resolve();
            } catch (Exception e) {
                call.reject(e.getMessage(), "CONTROL_FAILED", e);
            }
        });
    }

    /** 切換只聽聲音（true）／顯示畫面（false），從目前位置接續。 */
    @PluginMethod
    public void setAudioOnly(PluginCall call) {
        Boolean value = call.getBoolean("audioOnly");
        if (value == null) {
            call.reject("缺少 audioOnly", "INVALID_ARGUMENT");
            return;
        }
        worker.execute(() -> {
            try {
                TvCastManager m = TvCastManager.get(getContext());
                m.setAudioOnly(value);
                call.resolve(JSObject.fromJSONObject(m.state()));
            } catch (Exception e) {
                call.reject(e.getMessage(), "CONTROL_FAILED", e);
            }
        });
    }

    /** 跳到指定位置；position 為秒。 */
    @PluginMethod
    public void seek(PluginCall call) {
        Double position = call.getDouble("position");
        if (position == null || position.isNaN() || position.isInfinite() || position < 0) {
            call.reject("跳轉位置不正確", "INVALID_POSITION");
            return;
        }
        double target = position;
        worker.execute(() -> {
            try {
                TvCastManager.get(getContext()).seek(target);
                call.resolve();
            } catch (Exception e) {
                call.reject(e.getMessage(), "CONTROL_FAILED", e);
            }
        });
    }

    @PluginMethod
    public void stop(PluginCall call) {
        worker.execute(() -> {
            TvCastManager.get(getContext()).stop();
            call.resolve();
        });
    }

    @PluginMethod
    public void getState(PluginCall call) {
        try {
            call.resolve(JSObject.fromJSONObject(TvCastManager.get(getContext()).state()));
        } catch (Exception e) {
            call.reject("無法取得投放狀態：" + e.getMessage(), "STATE_FAILED", e);
        }
    }

    /** 前端指定 → 系統記錄的類型 → 依檔名推斷；都不明時當作 MP4（AVD 下載的影片多半是 MP4）。 */
    private String resolveMime(Uri uri, String requested) {
        if (isMedia(requested)) return requested;
        try {
            String type = getContext().getContentResolver().getType(uri);
            if (isMedia(type)) return type;
        } catch (Exception e) {
            Log.d(TAG, "無法取得檔案類型：" + e.getMessage());
        }
        String byName = CastProtocol.mimeForName(displayName(uri));
        return isMedia(byName) ? byName : "video/mp4";
    }

    private static boolean isMedia(String mime) {
        return mime != null && (mime.startsWith("video/") || mime.startsWith("audio/"));
    }

    private String displayName(Uri uri) {
        if ("file".equals(uri.getScheme())) return uri.getLastPathSegment();
        try (Cursor c = getContext().getContentResolver().query(
                uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (Exception e) {
            Log.d(TAG, "無法取得檔名：" + e.getMessage());
        }
        return uri.getLastPathSegment();
    }
}
