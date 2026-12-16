package com.mattpocock.avd;

import org.json.JSONObject;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 螢幕錄影的狀態持有者（design.md D4）。錄影在前景服務中進行，外掛（畫面）可能被銷毀，
 * 所以狀態放在這個單例；外掛重新載入時以 {@link #statusJson()} 取回，並掛上監聽。
 */
final class ScreenRecordManager {

    interface Listener {
        void onRecordStatus(JSONObject status);
    }

    private static final ScreenRecordManager INSTANCE = new ScreenRecordManager();

    static ScreenRecordManager get() {
        return INSTANCE;
    }

    /** 外掛（回報給畫面）與網頁錄影頁面都要聽狀態，所以是多個監聽者。 */
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private boolean recording;
    private long startedAtMs;
    private String fileName = "";
    private boolean countdown;
    /** 網頁錄影載入頁面、尋找影片中（尚未開始錄）。 */
    private boolean preparing;
    private long startsAtMs;
    private int maxDurationSec;
    private boolean audio;

    private ScreenRecordManager() {}

    void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    void removeListener(Listener l) {
        listeners.remove(l);
    }

    synchronized boolean isRecording() {
        return recording;
    }

    /** 錄影進行中或倒數中（都不可再開始，且都能被停止）。 */
    synchronized boolean isActive() {
        return recording || countdown || preparing;
    }

    /** 網頁錄影開始載入頁面：此時就算「進行中」，避免重複按。 */
    synchronized void onPreparing() {
        preparing = true;
        publish(statusJson());
    }

    /** 授權後、正式開始前的倒數。 */
    synchronized void onCountdown(long startsAt) {
        countdown = true;
        startsAtMs = startsAt;
        publish(statusJson());
    }

    /** 倒數中被取消：沒有任何檔案產生。 */
    synchronized void onCancelled() {
        countdown = false;
        preparing = false;
        recording = false;
        publish(statusJson());
    }

    synchronized void onStarted(String name, int maxSec, boolean withAudio) {
        countdown = false;
        preparing = false;
        recording = true;
        startedAtMs = System.currentTimeMillis();
        fileName = name;
        maxDurationSec = maxSec;
        audio = withAudio;
        publish(statusJson());
    }

    /** 錄影結束（成功存檔）。location 是給人看的位置，例如 Movies/AVD。 */
    synchronized void onSaved(String name, String uri, String location, boolean autoStopped) {
        recording = false;
        countdown = false;
        preparing = false;
        JSONObject o = statusJson();
        put(o, "saved", true);
        put(o, "autoStopped", autoStopped);
        put(o, "fileName", name);
        put(o, "uri", uri == null ? "" : uri);
        put(o, "location", location);
        publish(o);
    }

    /** 錄影失敗或被迫結束且沒有可用檔案。 */
    synchronized void onFailed(String message) {
        recording = false;
        countdown = false;
        preparing = false;
        JSONObject o = statusJson();
        put(o, "error", true);
        put(o, "message", message);
        publish(o);
    }

    synchronized JSONObject statusJson() {
        JSONObject o = new JSONObject();
        put(o, "recording", recording);
        put(o, "countdown", countdown);
        put(o, "preparing", preparing);
        put(o, "startsAt", countdown ? startsAtMs : 0);
        put(o, "maxDurationSec", recording ? maxDurationSec : 0);
        put(o, "audio", recording && audio);
        put(o, "startedAt", recording ? startedAtMs : 0);
        put(o, "fileName", recording ? fileName : "");
        return o;
    }

    private void publish(JSONObject status) {
        for (Listener l : listeners) l.onRecordStatus(status);
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (Exception ignored) {
            // JSONObject.put 只在 key 為 null 時丟例外
        }
    }
}
