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

        /** 網頁錄影的預覽畫面（縮圖的 data URL）；只有需要預覽的監聽者實作。 */
        default void onRecordPreview(String dataUrl) {}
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
    /** 本次是網頁錄影（背景虛擬螢幕），畫面才顯示預覽。 */
    private boolean web;
    /** 目前階段的說明文字（給預覽區顯示）。 */
    private String stage = "";
    /** 畫面是否正在看預覽；不在看（App 在背景）時服務不必費力擷取縮圖。 */
    private volatile boolean previewEnabled = true;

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
    synchronized void onPreparing(String stageText) {
        preparing = true;
        web = true;
        stage = stageText;
        publish(statusJson());
    }

    /** 階段說明改變（載入、已點擊、找到影片、播放中…），預覽區據此顯示。 */
    synchronized void onStage(String stageText) {
        stage = stageText;
        publish(statusJson());
    }

    void setPreviewEnabled(boolean enabled) {
        previewEnabled = enabled;
    }

    boolean isPreviewEnabled() {
        return previewEnabled;
    }

    boolean hasListeners() {
        return !listeners.isEmpty();
    }

    /** 送出一張預覽縮圖（不放進狀態，避免每次狀態查詢都帶一大段圖片）。 */
    void onPreview(String dataUrl) {
        for (Listener l : listeners) l.onRecordPreview(dataUrl);
    }

    private void clearWebState() {
        web = false;
        stage = "";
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
        clearWebState();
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
        clearWebState();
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
        clearWebState();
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
        put(o, "web", web);
        put(o, "stage", stage);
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
