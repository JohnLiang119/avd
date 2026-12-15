package com.mattpocock.avd;

import org.json.JSONObject;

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

    private Listener listener;
    private boolean recording;
    private long startedAtMs;
    private String fileName = "";

    private ScreenRecordManager() {}

    synchronized void setListener(Listener l) {
        listener = l;
    }

    synchronized void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    synchronized boolean isRecording() {
        return recording;
    }

    synchronized void onStarted(String name) {
        recording = true;
        startedAtMs = System.currentTimeMillis();
        fileName = name;
        publish(statusJson());
    }

    /** 錄影結束（成功存檔）。location 是給人看的位置，例如 Movies/AVD。 */
    synchronized void onSaved(String name, String uri, String location) {
        recording = false;
        JSONObject o = statusJson();
        put(o, "saved", true);
        put(o, "fileName", name);
        put(o, "uri", uri == null ? "" : uri);
        put(o, "location", location);
        publish(o);
    }

    /** 錄影失敗或被迫結束且沒有可用檔案。 */
    synchronized void onFailed(String message) {
        recording = false;
        JSONObject o = statusJson();
        put(o, "error", true);
        put(o, "message", message);
        publish(o);
    }

    synchronized JSONObject statusJson() {
        JSONObject o = new JSONObject();
        put(o, "recording", recording);
        put(o, "startedAt", recording ? startedAtMs : 0);
        put(o, "fileName", recording ? fileName : "");
        return o;
    }

    private void publish(JSONObject status) {
        Listener l = listener;
        if (l != null) l.onRecordStatus(status);
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (Exception ignored) {
            // JSONObject.put 只在 key 為 null 時丟例外
        }
    }
}
