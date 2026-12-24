package com.mattpocock.avd;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.PermissionState;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import androidx.activity.result.ActivityResult;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLException;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;
import com.yausername.ffmpeg.FFmpeg;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import android.net.wifi.WifiManager;

@CapacitorPlugin(
        name = "YoutubeDl",
        permissions = {
                // 早報鬧鐘的播放通知（含「停止」按鈕）。API 33 起為執行期權限；
                // 未授予時播放照常進行，失去的只是通知與停止按鈕。
                @Permission(alias = "notifications", strings = {Manifest.permission.POST_NOTIFICATIONS}),
                // 車機藍牙（OpenSpec car-bluetooth-connect）。API 31 起列出已配對裝置與開
                // RFCOMM 連線都需要這個執行期權限；更舊的版本上 BLUETOOTH 為安裝即授予，
                // 插件方法會跳過請求。
                @Permission(alias = "bluetooth", strings = {Manifest.permission.BLUETOOTH_CONNECT}),
                // 鬧鐘選檔清單列出全手機的 mp3／mp4（OpenSpec live-radio-alarm design.md D19）。
                // API 33+ 用 media，以下用 storage；打開清單時才請求，被拒時清單照樣列出本 App 自己的檔。
                @Permission(alias = "media", strings = {
                        Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO}),
                @Permission(alias = "storage", strings = {Manifest.permission.READ_EXTERNAL_STORAGE}),
                // API 28 以下寫入公用資料夾與相簿需要；下載開始前請求
                @Permission(alias = "writeStorage", strings = {Manifest.permission.WRITE_EXTERNAL_STORAGE})
        })
public class YoutubeDlPlugin extends Plugin {

    private LocalFileServer localServer;

    /**
     * App 內建的 PO Token provider（見 OpenSpec android-po-token-provider）。
     * null 表示未啟動，YouTube 下載不帶 token，行為與未導入本功能前相同。
     */
    private PoTokenServer poTokenServer;
    private PoTokenWebView poTokenWebView;
    /** yt-dlp `--plugin-dirs` 指向的目錄：底下每個子目錄是一個外掛套件 */
    private File ytdlpPluginDir;

    private static final String TAG = "YoutubeDlPlugin";
    private static final String TAG_POT = "PoToken";
    private boolean isInitialized = false;

    /**
     * 網路狀態探測固定端點：僅回應 204 且無內容，用於判定「已連線但能否連上網際網路」，
     * 不代表任何特定網站可用（見 show-network-status/design.md）。與 Windows/Tauri 端
     * （src-tauri/src/lib.rs 的 NETWORK_PROBE_URL）使用同一端點。
     */
    private static final String NETWORK_PROBE_URL = "https://www.gstatic.com/generate_204";

    @Override
    public void load() {
        super.load();
        try {
            YoutubeDL.getInstance().init(getContext());
            FFmpeg.getInstance().init(getContext());
            CronetDownloader.init(getContext());
            isInitialized = true;
            Log.d(TAG, "YoutubeDL, FFmpeg and Cronet initialized successfully.");
        } catch (YoutubeDLException e) {
            Log.e(TAG, "failed to initialize youtubedl-android", e);
        }
        setupPoTokenProvider();
    }

    /**
     * 啟動 PO Token provider：複製 yt-dlp 外掛到私有目錄、建立 WebView 鑄造器、
     * 在 127.0.0.1:4416 開本機伺服器。任何一步失敗就停用（fail-open），只記 log。
     */
    private void setupPoTokenProvider() {
        try {
            ytdlpPluginDir = installYtdlpPlugins();
            poTokenWebView = new PoTokenWebView(getContext());
            final PoTokenWebView webView = poTokenWebView;
            PoTokenServer server = new PoTokenServer(PoTokenServer.DEFAULT_PORT, webView::mint,
                    new PoTokenServer.Logger() {
                        @Override
                        public void info(String msg) {
                            Log.d(TAG_POT, msg);
                        }

                        @Override
                        public void warn(String msg, Throwable t) {
                            Log.w(TAG_POT, msg, t);
                        }
                    });
            server.start(fi.iki.elonen.NanoHTTPD.SOCKET_READ_TIMEOUT, true);
            poTokenServer = server;
            Log.d(TAG_POT, "PO Token provider 已啟動於 127.0.0.1:" + PoTokenServer.DEFAULT_PORT
                    + "，外掛目錄 " + ytdlpPluginDir);
        } catch (Exception e) {
            Log.w(TAG_POT, "PO Token provider 未啟動，YouTube 下載將不帶 token", e);
            poTokenServer = null;
            ytdlpPluginDir = null;
        }
    }

    /**
     * 把 assets/ytdlp-plugins 整棵複製到 noBackupFilesDir/ytdlp-plugins（每次啟動覆蓋，
     * 外掛隨 App 版本更新）。回傳的目錄即 `--plugin-dirs` 的值。
     */
    private File installYtdlpPlugins() throws java.io.IOException {
        File dir = new File(getContext().getNoBackupFilesDir(), "ytdlp-plugins");
        copyAssetTree("ytdlp-plugins", dir);
        return dir;
    }

    private void copyAssetTree(String assetPath, File dest) throws java.io.IOException {
        android.content.res.AssetManager assets = getContext().getAssets();
        String[] children = assets.list(assetPath);
        if (children == null || children.length == 0) {
            // 葉節點：檔案（本樹沒有空目錄）
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new java.io.IOException("無法建立目錄 " + parent);
            }
            try (java.io.InputStream in = assets.open(assetPath);
                 java.io.OutputStream out = new java.io.FileOutputStream(dest)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return;
        }
        if (!dest.exists() && !dest.mkdirs()) {
            throw new java.io.IOException("無法建立目錄 " + dest);
        }
        for (String child : children) {
            copyAssetTree(assetPath + "/" + child, new File(dest, child));
        }
    }

    /**
     * 讓 yt-dlp 載入 App 內建的 PO Token provider 外掛，並在每個 context 都先取 token。
     * 預設的 fetch_pot=auto 只在 client 政策標為必要時才取，web/mweb 的 player 階段因此不帶
     * token —— 正是被 bot 驗證擋下的那一步（見 android-po-token-provider/design.md 決策 5）。
     * provider 未啟動時不加任何選項，行為與未導入本功能前相同。
     */
    private void addPoTokenOptions(YoutubeDLRequest request) {
        if (poTokenServer == null || ytdlpPluginDir == null) return;
        request.addOption("--plugin-dirs", ytdlpPluginDir.getAbsolutePath());
        request.addOption("--extractor-args", "youtube:fetch_pot=always");
    }

    @PluginMethod
    public void getSharedUrl(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("url", MainActivity.sharedText);
        MainActivity.sharedText = null;
        call.resolve(ret);
    }

    /** 標題在檔名中保留的最大字元數，與前端 FILENAME_TITLE_MAX 一致。 */
    private static final int FILENAME_TITLE_MAX = 30;

    /** 檔名碰撞時的最大嘗試次數，與前端 FILENAME_COLLISION_MAX_TRIES 一致。 */
    private static final int FILENAME_COLLISION_MAX_TRIES = 100;

    /**
     * 組出下載檔案的名稱主體（不含副檔名），規則與前端
     * `src/services/fileNaming.ts` 的 buildDownloadFileName 一致。
     *
     * 兩端刻意維持各自的實作（分屬 Java 與 TS），規則對照如下，
     * 前端測試 `fileNaming.spec.ts` 為準：
     *
     *   ("#ちいかわ #chiikawa", "2026/06/29 03:50:12")
     *       -> "#ちいかわ #chiikawa__20260629_035012"
     *   ("a/b:c", "")            -> "a_b_c"
     *   ("", "2026/06/29 03:50:12") -> "video_20260629_035012"
     *   ("", "")                 -> "video_{當下毫秒}"
     *
     * @param pubTimeStr 形如 `yyyy/MM/dd HH:mm:ss`；空字串表示來源未提供發布時間。
     */
    private static String buildDownloadFileNameJava(String title, String pubTimeStr) {
        String base = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (base.length() > FILENAME_TITLE_MAX) {
            base = base.substring(0, FILENAME_TITLE_MAX);
        }
        base = base.trim().replaceAll("\\.+$", "").trim();

        // "2026/06/29 03:50:12" -> "20260629_035012"
        String stamp = "";
        if (pubTimeStr != null && pubTimeStr.length() >= 19) {
            stamp = pubTimeStr.substring(0, 10).replace("/", "")
                    + "_" + pubTimeStr.substring(11).replace(":", "");
        }

        if (!base.isEmpty() && !stamp.isEmpty()) return base + "__" + stamp;
        if (!base.isEmpty()) return base;
        if (!stamp.isEmpty()) return "video_" + stamp;
        return "video_" + System.currentTimeMillis();
    }

    /**
     * 尋找一個尚未被占用的檔名主體。
     *
     * 保留原有的兩層檢查（MediaStore 與檔案系統），但改為判斷「此名稱可否使用」
     * 而非「要不要中止」—— 碰撞絕不得使下載失敗。MediaStore 那一層仍需保留：
     * 媒體庫可能已登錄某個檔名而檔案系統路徑不同。
     */
    private String findAvailableBaseName(String base, String ext, Boolean isMp3) {
        for (int attempt = 0; attempt <= FILENAME_COLLISION_MAX_TRIES; attempt++) {
            String candidate = (attempt == 0) ? base : (base + "_" + attempt);
            if (!isFileNameTaken(candidate + ext, isMp3)) {
                return candidate;
            }
        }
        // 病態情形的最後退路，確保一定回傳可用名稱
        return base + "_" + System.currentTimeMillis();
    }

    /** 檢查某個檔名是否已被 MediaStore 登錄或已存在於公開目錄。 */
    private boolean isFileNameTaken(String fileName, Boolean isMp3) {
        try {
            android.net.Uri queryUri = (isMp3 != null && isMp3)
                ? android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                : android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            String[] projection = { android.provider.MediaStore.MediaColumns.DISPLAY_NAME };
            String selection = android.provider.MediaStore.MediaColumns.DISPLAY_NAME + " = ?";
            String[] selectionArgs = { fileName };
            try (android.database.Cursor cursor = getContext().getContentResolver()
                    .query(queryUri, projection, selection, selectionArgs, null)) {
                if (cursor != null && cursor.getCount() > 0) {
                    return true;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "MediaStore 檢查失敗，改以檔案系統判斷", e);
        }

        File publicDir = Environment.getExternalStoragePublicDirectory(
            (isMp3 != null && isMp3) ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES
        );
        File checkFile = new File(publicDir, fileName);
        return checkFile.exists() && checkFile.length() > 0;
    }

    /**
     * 解析階段專用的 yt-dlp 選項，與 Windows 端的 PARSE_RESILIENCE_ARGS 對稱。
     * 用意是讓失敗迅速浮現而非堆疊重試；下載路徑不套用。
     */
    private static void addParseResilienceOptions(YoutubeDLRequest request) {
        request.addOption("--socket-timeout", "15");
        request.addOption("--extractor-retries", "0");
        request.addOption("--retries", "2");
    }

    /** 限流的判斷片語，與前端 rateLimit.ts 的 RATE_LIMIT_PHRASES 一致。 */
    private static final String[] RATE_LIMIT_PHRASES = {
        "429", "too many requests", "412", "precondition failed",
        // 限流的間接徵狀：來源不回狀態碼，改回一個內容殘缺的頁面，
        // 使 extractor 抽不到必要欄位。實證見前端 rateLimit.ts 的註解
        // —— 官方帳號也中、同一帳號稍後就好、換 IP 就正常。
        "unable to extract secondary user id"
    };

    /** 退避重試的次數上限與初始間隔，與前端一致（2s → 4s → 8s，累計 14 秒）。 */
    private static final int RATE_LIMIT_MAX_RETRIES = 3;
    private static final long RATE_LIMIT_BASE_DELAY_MS = 2000L;

    /**
     * 判定一則錯誤訊息是否為來源限流。
     *
     * 限流會隨時間自行解除，性質與「影片不存在」「私人影片」等永久性失敗
     * 不同 —— 立即放棄會讓使用者看到一長串技術訊息並以為程式壞了。
     */
    private static boolean isRateLimited(String message) {
        if (message == null) return false;
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        for (String p : RATE_LIMIT_PHRASES) {
            if (lower.contains(p)) return true;
        }
        return false;
    }

    /** 第 attempt 次重試前應等待的毫秒數（attempt 自 1 起算）；超出上限回傳 0。 */
    private static long rateLimitBackoffMs(int attempt) {
        if (attempt < 1 || attempt > RATE_LIMIT_MAX_RETRIES) return 0L;
        return RATE_LIMIT_BASE_DELAY_MS * (1L << (attempt - 1));
    }

    /**
     * 執行解析用的 yt-dlp；遭遇來源限流時退避重試，與前端 runParseCommand 對稱。
     *
     * 僅對限流重試：其餘 extractor 失敗仍立即向外拋出，維持快速失敗。
     */
    private YoutubeDLResponse executeParseWithBackoff(YoutubeDLRequest request, String processId)
            throws YoutubeDLException, InterruptedException, YoutubeDL.CanceledException {
        YoutubeDLException lastError = null;
        for (int attempt = 0; attempt <= RATE_LIMIT_MAX_RETRIES; attempt++) {
            if (attempt > 0) {
                long delay = rateLimitBackoffMs(attempt);
                if (delay <= 0) break;
                Log.w(TAG, "來源限流，" + (delay / 1000) + " 秒後重試（第 " + attempt + " 次）");
                Thread.sleep(delay);
            }
            try {
                return YoutubeDL.getInstance().execute(request, processId);
            } catch (YoutubeDLException e) {
                if (!isRateLimited(e.getMessage())) throw e;
                lastError = e;
            }
        }
        throw lastError;
    }

    /**
     * 套用前端傳來的批次範圍參數（成對的旗標與值，例如
     * `--playlist-end 200` 或 `--playlist-items 201-400`）。
     * 範圍由前端依該來源的已抓進度決定，兩平台共用同一套邏輯。
     */
    private static void addRangeOptions(YoutubeDLRequest request, java.util.List<String> rangeArgs) {
        if (rangeArgs == null) return;
        for (int i = 0; i + 1 < rangeArgs.size(); i += 2) {
            request.addOption(rangeArgs.get(i), rangeArgs.get(i + 1));
        }
    }

    /** 將 rangeArgs 由 JSArray 轉為字串清單；缺漏或格式異常時視為無範圍限制。 */
    private static java.util.List<String> readRangeArgs(PluginCall call) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            com.getcapacitor.JSArray arr = call.getArray("rangeArgs");
            if (arr == null) return out;
            for (Object o : arr.toList()) {
                if (o != null) out.add(String.valueOf(o));
            }
        } catch (Exception e) {
            Log.w(TAG, "rangeArgs 解讀失敗，本次不套用批次範圍", e);
            out.clear();
        }
        return out;
    }

    @PluginMethod
    public void parsePlaylist(PluginCall call) {
        String url = call.getString("url");
        if (url == null || url.isEmpty()) {
            call.reject("Must provide an url");
            return;
        }
        // 由前端傳入 processId，取消時據以呼叫 destroyProcessById。
        final String processId = call.getString("processId", "avd_parse");
        final java.util.List<String> rangeArgs = readRangeArgs(call);

        new Thread(() -> {
            try {
                YoutubeDLRequest request = new YoutubeDLRequest(url);
                request.addOption("--flat-playlist");
                request.addOption("-J");
                request.addOption("--no-warnings");
                addParseResilienceOptions(request);
                addRangeOptions(request, rangeArgs);

                YoutubeDLResponse response = executeParseWithBackoff(request, processId);
                String jsonStr = response.getOut();

                org.json.JSONObject data = new org.json.JSONObject(jsonStr);
                String channelName = data.optString("uploader", data.optString("channel", data.optString("uploader_id", "頻道主")));
                String rawTitle = data.optString("title", "播放清單");
                String channelTitle = channelName;
                String playlistTitle = rawTitle;

                org.json.JSONArray entries = data.optJSONArray("entries");
                if (entries == null && (data.has("id") || data.has("url"))) {
                    entries = new org.json.JSONArray();
                    entries.put(data);
                }

                com.getcapacitor.JSArray itemsArr = new com.getcapacitor.JSArray();

                // 各分頁本批的回傳筆數，供前端逐序列推進進度。
                org.json.JSONObject sequenceReturns = new org.json.JSONObject();
                if (entries != null) {
                    processEntriesHelper(url, entries, itemsArr, processId, rangeArgs, true, sequenceReturns);
                }

                JSObject ret = new JSObject();
                ret.put("channelTitle", channelTitle);
                ret.put("playlistTitle", playlistTitle);
                ret.put("items", itemsArr);
                if (sequenceReturns.length() > 0) {
                    ret.put("sequenceReturns", sequenceReturns);
                }
                call.resolve(ret);
            } catch (YoutubeDL.CanceledException e) {
                // 使用者主動取消，非故障：以可辨識的訊息回覆，前端不顯示為錯誤。
                Log.i(TAG, "Playlist parse canceled by user");
                call.reject("PARSE_CANCELLED_BY_USER");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Log.i(TAG, "Playlist parse interrupted");
                call.reject("PARSE_CANCELLED_BY_USER");
            } catch (Exception e) {
                Log.e(TAG, "Failed to parse playlist", e);
                call.reject("解析播放清單失敗: " + e.getMessage());
            }
        }).start();
    }

    /**
     * 補齊清單項目的 metadata：以單次呼叫帶多個網址，回傳 NDJSON。
     *
     * 刻意不套用 addParseResilienceOptions —— 其中的 `--extractor-retries 0`
     * 是列表階段「快速失敗」的設定。補齊面對的主要失敗是來源限流，
     * 那是暫時性的，重試由前端的分塊退避負責。
     */
    @PluginMethod
    public void enrichItems(PluginCall call) {
        com.getcapacitor.JSArray urlsArr = call.getArray("urls");
        if (urlsArr == null || urlsArr.length() == 0) {
            call.reject("Must provide urls");
            return;
        }
        final String processId = call.getString("processId", "avd_enrich");
        final java.util.List<String> urls = new java.util.ArrayList<>();
        try {
            for (Object o : urlsArr.toList()) {
                if (o != null) urls.add(String.valueOf(o));
            }
        } catch (Exception e) {
            call.reject("urls 解讀失敗: " + e.getMessage());
            return;
        }

        new Thread(() -> {
            try {
                // 第一個網址交給 YoutubeDLRequest，其餘以 addOption 附加 ——
                // 該類別的建構子只收單一 url，但額外的位置參數同樣會被帶到命令列。
                YoutubeDLRequest request = new YoutubeDLRequest(urls.get(0));
                for (int i = 1; i < urls.size(); i++) {
                    request.addOption(urls.get(i));
                }
                request.addOption("--dump-json");
                request.addOption("--skip-download");
                request.addOption("--no-warnings");
                request.addOption("--socket-timeout", "15");
                request.addOption("--retries", "2");
                addPoTokenOptions(request);

                YoutubeDLResponse response = YoutubeDL.getInstance().execute(request, processId);
                JSObject ret = new JSObject();
                ret.put("ndjson", response.getOut() == null ? "" : response.getOut());
                call.resolve(ret);
            } catch (YoutubeDL.CanceledException e) {
                call.reject("ENRICH_CANCELLED_BY_USER");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                call.reject("ENRICH_CANCELLED_BY_USER");
            } catch (Exception e) {
                // 補齊是增益：失敗只回報訊息，由前端決定保留退化標籤。
                Log.w(TAG, "補齊失敗", e);
                call.reject("補齊失敗: " + e.getMessage());
            }
        }).start();
    }

    /**
     * 中止進行中的播放清單解析。
     * 與 cancelDownload 分離：兩者管的是不同的行程，取消解析不應波及下載。
     */
    @PluginMethod
    public void cancelParsePlaylist(PluginCall call) {
        String processId = call.getString("processId", "avd_parse");
        try {
            YoutubeDL.getInstance().destroyProcessById(processId);
        } catch (Exception e) {
            Log.w(TAG, "取消解析失敗: " + processId, e);
        }
        call.resolve();
    }

    /**
     * 自子清單 entry 取出序列識別（分頁名），與前端 sequenceKeyOf 對稱。
     * 如 `.../channel/UCxxx/videos` -> `videos`。
     */
    private static String sequenceKeyOf(org.json.JSONObject entry, int index) {
        String wp = entry == null ? "" : entry.optString("webpage_url", entry.optString("url", ""));
        int q = wp.indexOf('?');
        String path = (q >= 0 ? wp.substring(0, q) : wp).replaceAll("/+$", "");
        int slash = path.lastIndexOf('/');
        String seg = slash >= 0 ? path.substring(slash + 1) : "";
        return seg.isEmpty() ? ("seq" + index) : seg;
    }

    /**
     * 由解析結果組出 TikTok 的正式影片網址，與前端 buildTikTokVideoUrl 對稱。
     *
     * yt-dlp 的 TikTok entry 實際上已直接帶完整網址，此處只處理它沒帶的退化
     * 情形：`tiktok.com/video/{id}` 不被 TikTok extractor 接受，會落入 generic
     * extractor 並導向 404，必須帶上 `@handle` 區段。
     *
     * Douyin 不需要對應處理 —— 實測 `douyin.com/video/{id}` 可正確解析。
     */
    private static String buildTikTokVideoUrl(String videoId, org.json.JSONObject entry, String sourceUrl) {
        // 只取 uploader：實測 channel 是顯示名稱、uploader_id 是純數字 id，
        // 兩者拿來組網址都會組出錯的。
        String handle = (entry != null) ? entry.optString("uploader", "") : "";
        if (handle == null || handle.trim().isEmpty()) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("tiktok\\.com/@([\\w.\\-]+)").matcher(sourceUrl);
            handle = m.find() ? m.group(1) : "";
        }
        handle = handle.trim();
        if (handle.startsWith("@")) {
            handle = handle.substring(1);
        }
        // 兩個來源都取不到時保留舊格式，結果不會比現況更差。
        if (handle.isEmpty()) {
            return "https://www.tiktok.com/video/" + videoId;
        }
        return "https://www.tiktok.com/@" + handle + "/video/" + videoId;
    }

    private void processEntriesHelper(String originalUrl, org.json.JSONArray entries,
            com.getcapacitor.JSArray itemsArr, String processId, java.util.List<String> rangeArgs,
            boolean isTopLevel, org.json.JSONObject sequenceReturns) throws Exception {
        // 搜尋來源（ytsearchN: 虛擬網址）只留單支影片：flat 模式下影片 entry 的
        // ie_key 固定為 "Youtube"，命中的頻道（YoutubeTab）／播放清單直接丟棄、
        // 不展開 —— 誤入下方的子清單展開會把整個頻道灌進搜尋明細。
        // 桌面端 sourceProfiles.ts 的 isSearchVideoEntry 為同一規則，兩端須同步。
        boolean isSearchSource = originalUrl != null && originalUrl.startsWith("ytsearch");
        for (int i = 0; i < entries.length(); i++) {
            org.json.JSONObject entry = entries.getJSONObject(i);
            if (isSearchSource && !"Youtube".equals(entry.optString("ie_key", ""))) {
                continue;
            }
            String rawItemTitle = entry.optString("title", entry.optString("fulltitle", "影片 " + (i + 1)));
            String itemTitle = rawItemTitle;
            String videoId = entry.optString("id", entry.optString("url", String.valueOf(i)));
            String itemUrl = entry.optString("url", entry.optString("webpage_url", ""));
            String entryType = entry.optString("_type", "");
            String ieKey = entry.optString("ie_key", "");

            boolean isSubPlaylist = entryType.equals("playlist") ||
                                   entryType.equals("multi_video") ||
                                   ieKey.equals("YoutubePlaylist") ||
                                   ieKey.equals("YoutubeTab") ||
                                   (itemUrl != null && (itemUrl.contains("list=PL") || itemUrl.contains("/playlist?list="))) ||
                                   (videoId != null && videoId.startsWith("PL"));

            if (isSubPlaylist && (itemUrl != null || videoId != null)) {
                // 內嵌 entries 優先：`--playlist-end N` 打在頻道網址上時，
                // 各分頁的內嵌結果已各自被裁到 N，與逐分頁呼叫完全相同。
                org.json.JSONArray inline = entry.optJSONArray("entries");
                if (inline != null && inline.length() > 0) {
                    int before = itemsArr.length();
                    processEntriesHelper(originalUrl, inline, itemsArr, processId, rangeArgs, false, sequenceReturns);
                    if (isTopLevel) {
                        sequenceReturns.put(sequenceKeyOf(entry, i), itemsArr.length() - before);
                    }
                    continue;
                }

                try {
                    String subUrl = (itemUrl != null && itemUrl.startsWith("http"))
                            ? itemUrl
                            : "https://www.youtube.com/playlist?list=" + (videoId != null ? videoId : itemUrl);
                    YoutubeDLRequest subReq = new YoutubeDLRequest(subUrl);
                    subReq.addOption("--flat-playlist");
                    subReq.addOption("-J");
                    subReq.addOption("--no-warnings");
                    addParseResilienceOptions(subReq);
                    // 子清單沿用同一批次範圍，否則頻道的分頁展開會繞過上限。
                    addRangeOptions(subReq, rangeArgs);

                    YoutubeDLResponse subResp = executeParseWithBackoff(subReq, processId);
                    org.json.JSONObject subData = new org.json.JSONObject(subResp.getOut());
                    org.json.JSONArray subEntries = subData.optJSONArray("entries");
                    if (subEntries != null && subEntries.length() > 0) {
                        int before = itemsArr.length();
                        processEntriesHelper(originalUrl, subEntries, itemsArr, processId, rangeArgs, false, sequenceReturns);
                        if (isTopLevel) {
                            sequenceReturns.put(sequenceKeyOf(entry, i), itemsArr.length() - before);
                        }
                        continue;
                    }
                } catch (YoutubeDL.CanceledException e) {
                    // 取消必須向外傳遞，否則會被當成「這個子清單展開失敗」而繼續跑下一個。
                    throw e;
                } catch (Exception e) {
                    Log.w(TAG, "Failed to expand sub-playlist in Android: " + itemUrl, e);
                }
            }

            if (!itemUrl.startsWith("http")) {
                String targetId = itemUrl.isEmpty() ? videoId : itemUrl;
                if (originalUrl.contains("douyin.com")) {
                    itemUrl = "https://www.douyin.com/video/" + targetId;
                } else if (originalUrl.contains("tiktok.com")) {
                    itemUrl = buildTikTokVideoUrl(targetId, entry, originalUrl);
                } else {
                    itemUrl = "https://www.youtube.com/watch?v=" + targetId;
                }
            }

            double duration = entry.optDouble("duration", 0);
            String durationStr = "";
            if (duration > 0) {
                int mins = (int) (duration / 60);
                int secs = (int) (duration % 60);
                durationStr = mins + ":" + (secs < 10 ? "0" : "") + secs;
            }

            JSObject itemObj = new JSObject();
            itemObj.put("id", videoId);
            itemObj.put("url", itemUrl);
            itemObj.put("title", itemTitle);
            itemObj.put("durationStr", durationStr);
            // 頻道名供前端「只列中文」啟發式判斷補強英文標題的情形
            itemObj.put("channel", entry.optString("channel", entry.optString("uploader", "")));
            itemsArr.put(itemObj);
        }
    }

    private String parseDeviceName(String ua) {
        if (ua == null) return "未知設備";
        ua = ua.toLowerCase();
        if (ua.contains("ipad")) return "iPad";
        if (ua.contains("iphone")) return "iPhone";
        if (ua.contains("macintosh") || ua.contains("mac os x")) return "Mac";
        if (ua.contains("windows")) return "Windows PC";
        if (ua.contains("android")) return "Android 設備";
        if (ua.contains("tizen") || ua.contains("webos") || ua.contains("smart-tv")) return "智慧電視";
        return "未知設備";
    }

    @PluginMethod
    public void resolveChannel(PluginCall call) {
        String input = call.getString("input", "");
        if (input == null || input.trim().isEmpty()) {
            call.reject("請輸入頻道網址或 ID");
            return;
        }

        new Thread(() -> {
            try {
                String raw = input.trim();
                
                // 1. 若已經是 UC 開頭的 Channel ID
                if (raw.matches("^UC[a-zA-Z0-9_-]{22}$")) {
                    JSObject ret = new JSObject();
                    ret.put("channelId", raw);
                    ret.put("title", raw);
                    ret.put("thumbnail", "");
                    call.resolve(ret);
                    return;
                }

                // 2. 若網址已包含 channel/UC...
                java.util.regex.Matcher mChan = java.util.regex.Pattern.compile("youtube\\.com/channel/(UC[a-zA-Z0-9_-]{22})", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(raw);
                if (mChan.find()) {
                    JSObject ret = new JSObject();
                    ret.put("channelId", mChan.group(1));
                    ret.put("title", mChan.group(1));
                    ret.put("thumbnail", "");
                    call.resolve(ret);
                    return;
                }

                // 3. 處理 @handle 或一般網址
                String targetUrl = raw;
                if (raw.startsWith("@")) {
                    targetUrl = "https://www.youtube.com/" + raw;
                } else if (!raw.startsWith("http")) {
                    targetUrl = "https://www.youtube.com/@" + raw;
                }

                String channelId = "";
                String title = "";
                String thumbnail = "";

                // 先透過 HttpURLConnection 嘗試高速讀取網頁
                try {
                    java.net.URL urlObj = new java.net.URL(targetUrl);
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) urlObj.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
                    conn.setRequestProperty("Accept-Language", "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setInstanceFollowRedirects(true);

                    if (conn.getResponseCode() == 200) {
                        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                            StringBuilder sb = new StringBuilder();
                            String line;
                            while ((line = reader.readLine()) != null) {
                                sb.append(line);
                                if (sb.length() > 500000) break;
                            }
                            String html = sb.toString();
                            
                            java.util.regex.Matcher m1 = java.util.regex.Pattern.compile("\"channelId\":\\s*\"(UC[a-zA-Z0-9_-]{22})\"").matcher(html);
                            if (m1.find()) {
                                channelId = m1.group(1);
                            } else {
                                java.util.regex.Matcher m2 = java.util.regex.Pattern.compile("<meta\\s+itemprop=\"channelId\"\\s+content=\"(UC[a-zA-Z0-9_-]{22})\"").matcher(html);
                                if (m2.find()) {
                                    channelId = m2.group(1);
                                }
                            }

                            java.util.regex.Matcher mt = java.util.regex.Pattern.compile("<meta\\s+property=\"og:title\"\\s+content=\"([^\"]+)\"").matcher(html);
                            if (mt.find()) {
                                title = mt.group(1);
                            }
                            
                            java.util.regex.Matcher mi = java.util.regex.Pattern.compile("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"").matcher(html);
                            if (mi.find()) {
                                thumbnail = mi.group(1);
                            }
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "HttpURLConnection fetch channel page failed, fallback to yt-dlp", e);
                }

                // 4. 若 Http 讀取未拿到 channelId，呼叫 youtubedl-android
                if (channelId == null || channelId.isEmpty()) {
                    YoutubeDLRequest request = new YoutubeDLRequest(targetUrl);
                    request.addOption("--flat-playlist");
                    request.addOption("-J");
                    request.addOption("--playlist-end", "1");
                    request.addOption("--no-warnings");

                    YoutubeDLResponse response = YoutubeDL.getInstance().execute(request);
                    String jsonStr = response.getOut();
                    org.json.JSONObject data = new org.json.JSONObject(jsonStr);

                    channelId = data.optString("channel_id", "");
                    if (channelId.isEmpty() && data.has("uploader_id")) {
                        String uid = data.optString("uploader_id", "");
                        if (uid.startsWith("UC")) channelId = uid;
                    }
                    if (title.isEmpty()) {
                        title = data.optString("uploader", data.optString("channel", raw));
                    }
                }

                if (channelId != null && !channelId.isEmpty()) {
                    JSObject ret = new JSObject();
                    ret.put("channelId", channelId);
                    ret.put("title", title.isEmpty() ? channelId : title);
                    ret.put("thumbnail", thumbnail);
                    call.resolve(ret);
                } else {
                    call.reject("無法識別 YouTube 頻道 ID，請確認頻道網址或直接提供 channel/UC... 連結");
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed to resolve channel", e);
                call.reject("解析頻道失敗: " + e.getMessage());
            }
        }).start();
    }

    /**
     * 主畫面網路狀態探測：只有取得預期的 204 才視為 online。
     * 任何失敗（DNS、逾時、連線被拒、非預期狀態碼）一律回傳 online=false，
     * 不以 call.reject 回報例外——呼叫端（useNetworkStatus）依 online 值
     * 區分 online 與 degraded，此處不代為判斷。
     */
    @PluginMethod
    public void probeInternetConnectivity(PluginCall call) {
        int timeoutMs = call.getInt("timeoutMs", 4000);
        int effectiveTimeoutMs = Math.max(timeoutMs, 1);

        new Thread(() -> {
            boolean online;
            try {
                java.net.URL urlObj = new java.net.URL(NETWORK_PROBE_URL);
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) urlObj.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(effectiveTimeoutMs);
                conn.setReadTimeout(effectiveTimeoutMs);
                conn.setInstanceFollowRedirects(false);
                online = conn.getResponseCode() == 204;
            } catch (Exception e) {
                online = false;
            }

            JSObject ret = new JSObject();
            ret.put("online", online);
            call.resolve(ret);
        }).start();
    }

    @PluginMethod
    public void startLocalServer(PluginCall call) {
        if (localServer != null && localServer.isAlive()) {
            JSObject ret = new JSObject();
            ret.put("url", "http://" + getLocalIpAddress() + ":" + localServer.getListeningPort());
            ret.put("mdnsUrl", "");
            call.resolve(ret);
            return;
        }
        
        try {
            localServer = new LocalFileServer(getContext(), 8080, (totalSpeed, speeds, userAgents) -> {
                JSObject obj = new JSObject();
                obj.put("speed", totalSpeed);
                JSObject devicesObj = new JSObject();
                for (java.util.Map.Entry<String, Long> entry : speeds.entrySet()) {
                    String ip = entry.getKey();
                    String ua = userAgents.get(ip);
                    String friendlyName = parseDeviceName(ua);
                    devicesObj.put(ip + " (" + friendlyName + ")", entry.getValue());
                }
                obj.put("devices", devicesObj);
                notifyListeners("serverUploadSpeed", obj);
            });
            localServer.start();
            
            // 啟動 KeepAliveService 防止休眠
            android.content.Intent serviceIntent = new android.content.Intent(getContext(), KeepAliveService.class);
            serviceIntent.setAction("START");
            androidx.core.content.ContextCompat.startForegroundService(getContext(), serviceIntent);
            
            String ip = getLocalIpAddress();
            
            JSObject ret = new JSObject();
            ret.put("url", "http://" + ip + ":8080");
            ret.put("mdnsUrl", "");
            call.resolve(ret);
        } catch (Exception e) {
            String msg = e.getMessage();
            if (msg != null && (msg.contains("Address already in use") || msg.contains("EADDRINUSE"))) {
                // The port is already bound, likely by a previous instance of our own service.
                // We can assume it's running and just return the IP.
                String ip = getLocalIpAddress();
                JSObject ret = new JSObject();
                ret.put("url", "http://" + ip + ":8080");
                ret.put("mdnsUrl", "");
                call.resolve(ret);
            } else {
                call.reject("Failed to start local server", e);
            }
        }
    }
    
    @PluginMethod
    public void stopLocalServer(PluginCall call) {
        if (localServer != null) {
            localServer.stop();
            localServer = null;
            
            // 停止 KeepAliveService
            android.content.Intent stopIntent = new android.content.Intent(getContext(), KeepAliveService.class);
            stopIntent.setAction("STOP");
            getContext().startService(stopIntent);
        }

        call.resolve();
    }
    
    private String getLocalIpAddress() {
        try {
            for (Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces(); en.hasMoreElements();) {
                NetworkInterface intf = en.nextElement();
                for (Enumeration<InetAddress> enumIpAddr = intf.getInetAddresses(); enumIpAddr.hasMoreElements();) {
                    InetAddress inetAddress = enumIpAddr.nextElement();
                    if (!inetAddress.isLoopbackAddress() && inetAddress instanceof java.net.Inet4Address) {
                        String ip = inetAddress.getHostAddress();
                        if (ip != null) {
                            return ip;
                        }
                    }
                }
            }
        } catch (Exception ex) {
            Log.e(TAG, "IP Address extraction failed", ex);
        }
        return "127.0.0.1";
    }

    @PermissionCallback
    private void downloadPermissionCallback(PluginCall call) {
        if (getPermissionState("writeStorage") == PermissionState.GRANTED) {
            download(call);
        } else {
            call.reject("需要「儲存」權限才能把下載的檔案存到相簿");
        }
    }

    /** 讓媒體庫收錄剛寫入的檔案並回傳 content URI；逾時或失敗回傳 null。 */
    private android.net.Uri scanIntoMediaStore(File file) throws InterruptedException {
        final android.net.Uri[] result = new android.net.Uri[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        android.media.MediaScannerConnection.scanFile(getContext(),
                new String[]{file.getAbsolutePath()}, null, (path, scanned) -> {
                    result[0] = scanned;
                    latch.countDown();
                });
        latch.await(10, java.util.concurrent.TimeUnit.SECONDS);
        return result[0];
    }

    @PluginMethod
    public void download(PluginCall call) {
        if (!isInitialized) {
            call.reject("YoutubeDL engine not initialized");
            return;
        }
        String url = call.getString("url");
        Boolean isMp3 = call.getBoolean("mp3", false);
        String subFolder = call.getString("subFolder", "");
        String processId = call.getString("processId", java.util.UUID.randomUUID().toString());
        String cleanSubFolder = (subFolder != null && !subFolder.isEmpty()) ? subFolder.replaceAll("[\\\\/:*?\"<>|]", "_").trim() : "";

        if (url == null || url.isEmpty()) {
            call.reject("Must provide an url");
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && getPermissionState("writeStorage") != PermissionState.GRANTED) {
            requestPermissionForAlias("writeStorage", call, "downloadPermissionCallback");
            return;
        }

        call.setKeepAlive(true);
        
        android.content.Intent serviceIntent = new android.content.Intent(getContext(), KeepAliveService.class);
        serviceIntent.setAction("START");
        try {
            androidx.core.content.ContextCompat.startForegroundService(getContext(), serviceIntent);
        } catch (Exception e) {
            Log.e(TAG, "Failed to start Foreground Service", e);
        }

        new Thread(() -> {
            try {
                File downloadDir = getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                
                try {
                    SharedPreferences prefs = getContext().getSharedPreferences("avd_prefs", Context.MODE_PRIVATE);
                    String lastCheck = prefs.getString("last_engine_update_check", "");
                    String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
                    
                    if (!today.equals(lastCheck)) {
                        JSObject initObj = new JSObject();
                        initObj.put("line", "正在檢查並更新核心引擎 (每日首次)...");
                        notifyListeners("downloadProgress", initObj);
                        
                        YoutubeDL.getInstance().updateYoutubeDL(getContext(), YoutubeDL.UpdateChannel.NIGHTLY.INSTANCE);
                        
                        prefs.edit().putString("last_engine_update_check", today).apply();
                        Log.d(TAG, "YoutubeDL engine update checked and updated for today: " + today);
                    } else {
                        Log.d(TAG, "YoutubeDL engine update check skipped (already checked today: " + today + ")");
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Failed to update yt-dlp, continuing with current version", e);
                }

                Log.d(TAG, "Starting download for: " + url);
                String videoTitle = "";
                String pubTimeStr = "";
                String channelPrefix = "";
                
                String tiktokDownloadUrl = null;
                boolean isTiktok = url.contains("tiktok.com");
                
                if (isTiktok) {
                    JSObject initProgressObj = new JSObject();
                    initProgressObj.put("line", "正在透過專屬通道解析 TikTok...");
                    notifyListeners("downloadProgress", initProgressObj);
                    
                    String apiUrl = "https://www.tikwm.com/api/?url=" + java.net.URLEncoder.encode(url, "UTF-8") + "&hd=1";
                    java.net.URL apiObj = new java.net.URL(apiUrl);
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) apiObj.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    
                    StringBuilder responseBuilder = new StringBuilder();
                    try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream()))) {
                        String inputLine;
                        while ((inputLine = in.readLine()) != null) {
                            responseBuilder.append(inputLine);
                        }
                    }
                    
                    org.json.JSONObject tikJson = new org.json.JSONObject(responseBuilder.toString());
                    if (tikJson.optInt("code", -1) != 0) {
                        throw new Exception("TikTok 解析失敗: " + tikJson.optString("msg", "未知錯誤"));
                    }
                    org.json.JSONObject tikData = tikJson.getJSONObject("data");
                    
                    videoTitle = tikData.optString("title", "");
                    long createTime = tikData.optLong("create_time", 0);
                    if (createTime > 0) {
                        try {
                            SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US);
                            pubTimeStr = sdf.format(new Date(createTime * 1000L));
                        } catch (Exception ignored) {}
                    }
                    org.json.JSONObject author = tikData.optJSONObject("author");
                    if (author != null) {
                        channelPrefix = author.optString("nickname", author.optString("unique_id", ""));
                    }

                    if (isMp3 != null && isMp3) {
                        tiktokDownloadUrl = tikData.getString("music");
                    } else {
                        tiktokDownloadUrl = tikData.optString("hdplay", tikData.optString("play", ""));
                    }
                    
                    if (tiktokDownloadUrl.isEmpty()) {
                        throw new Exception("無法獲取 TikTok 下載直鏈");
                    }
                    if (tiktokDownloadUrl.startsWith("/")) {
                        tiktokDownloadUrl = "https://www.tikwm.com" + tiktokDownloadUrl;
                    }
                    
                    if (!videoTitle.isEmpty()) {
                        JSObject titleObj = new JSObject();
                        titleObj.put("title", videoTitle);
                        if (!pubTimeStr.isEmpty()) titleObj.put("publishTimeStr", pubTimeStr);
                        if (!channelPrefix.isEmpty()) titleObj.put("channelPrefix", channelPrefix);
                        notifyListeners("downloadProgress", titleObj);
                    }
                } else {
                    try {
                        // 刻意不使用 YoutubeDL.getInfo() 的 VideoInfo 型別封裝：
                        // 該 mapper（youtubedl-android 0.18.1）的 24 個 getter 中沒有任何 timestamp
                        // 相關方法，只能取到 upload_date，導致發布時間永遠是當日午夜。
                        // getInfo() 內部本就執行 --dump-json，改為自行解析原始 JSON 後
                        // 網路往返次數不變，卻能取得精確的 timestamp，並順帶取得 live_status。
                        YoutubeDLRequest infoRequest = new YoutubeDLRequest(url);
                        infoRequest.addOption("--dump-json");
                        infoRequest.addOption("--skip-download");
                        infoRequest.addOption("--no-warnings");
                        addPoTokenOptions(infoRequest);

                        YoutubeDLResponse infoResponse = YoutubeDL.getInstance().execute(infoRequest);
                        String infoJson = infoResponse.getOut() == null ? "" : infoResponse.getOut().trim();

                        if (!infoJson.isEmpty()) {
                            org.json.JSONObject info = new org.json.JSONObject(infoJson);

                            String t = info.optString("title", "");
                            if (!t.isEmpty()) videoTitle = t;

                            String uploader = info.optString("uploader", info.optString("channel", ""));
                            if (!uploader.isEmpty()) channelPrefix = uploader;

                            // 時間解析順序與前端 enrichment 的解析一致：
                            // timestamp（秒）優先，缺才退回 upload_date 的當日午夜。
                            long ts = info.optLong("timestamp", 0L);
                            if (ts > 0) {
                                pubTimeStr = new java.text.SimpleDateFormat("yyyy/MM/dd HH:mm:ss", java.util.Locale.getDefault())
                                        .format(new java.util.Date(ts * 1000L));
                            } else {
                                String uploadDate = info.optString("upload_date", "");
                                if (uploadDate.length() == 8) {
                                    pubTimeStr = uploadDate.substring(0, 4) + "/" + uploadDate.substring(4, 6)
                                            + "/" + uploadDate.substring(6, 8) + " 00:00:00";
                                }
                            }

                            JSObject titleObj = new JSObject();
                            if (!videoTitle.isEmpty()) titleObj.put("title", videoTitle);
                            if (!pubTimeStr.isEmpty()) titleObj.put("publishTimeStr", pubTimeStr);
                            if (!channelPrefix.isEmpty()) titleObj.put("channelPrefix", channelPrefix);
                            notifyListeners("downloadProgress", titleObj);
                        }
                    } catch (Exception e) {
                        // YouTube 的 bot 驗證綁定網路 IP，正式下載必然再被擋，
                        // 多打一輪 player API 只會讓共用 IP 更快被標記：直接以原訊息結束，
                        // 交由前端判定為確定性錯誤（見 fix-bot-check-no-retry）。
                        if (isBotCheckError(e)) {
                            throw e;
                        }
                        // 其他解析失敗不中斷下載，欄位留空由後續流程補齊
                        Log.w(TAG, "Could not fetch video metadata", e);
                    }
                }

                if (videoTitle.isEmpty()) {
                    videoTitle = "video_" + System.currentTimeMillis();
                }

                // 檔名帶入發布時間，與前端 fileNaming.ts 的 buildDownloadFileName 同規則。
                String cleanTitle = buildDownloadFileNameJava(videoTitle, pubTimeStr);

                String targetExt = (isMp3 != null && isMp3) ? ".mp3" : ".mp4";
                // 碰撞時遞增改名，不再中止下載：TikTok／Douyin 同描述的多支影片
                // 本來就是不同影片，把它們判成「重複」是誤判（見 fix-filename-collision）。
                cleanTitle = findAvailableBaseName(cleanTitle, targetExt, isMp3);
                String targetFilename = cleanTitle + targetExt;

                File videoFile = null;
                File finalFile = null;
                String finalExt = "mp4";

                if (isTiktok) {
                    String ext = (isMp3 != null && isMp3) ? "mp3" : "mp4";
                    finalExt = ext;
                    videoFile = new File(downloadDir, cleanTitle + "_temp." + ext);
                    
                    CronetDownloader cronetDownloader = new CronetDownloader();
                    activeDownloaders.put(processId, cronetDownloader);
                    java.util.Map<String, String> headers = new java.util.HashMap<>();
                    headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/144.0.0.0 Safari/537.36");
                    
                    downloadSync(cronetDownloader, tiktokDownloadUrl, headers, videoFile, "下載中...", processId);
                    activeDownloaders.remove(processId);
                    
                    JSObject processObj = new JSObject();
                    processObj.put("line", "正在處理影片檔案...");
                    notifyListeners("downloadProgress", processObj);
                    
                    finalFile = new File(downloadDir, cleanTitle + "." + ext);
                    videoFile.renameTo(finalFile);
                    if (videoFile.exists()) videoFile.delete();

                } else {
                    // 使用 yt-dlp 原生下載（繞過 YouTube n 參數限速）
                    YoutubeDLRequest request = new YoutubeDLRequest(url);
                    request.addOption("--no-warnings");
                    request.addOption("--retries", "3");
                    request.addOption("--fragment-retries", "3");
                    request.addOption("--extractor-retries", "3");
                    addPoTokenOptions(request);

                    if (isMp3 != null && isMp3) {
                        finalExt = "mp3";
                        request.addOption("-x");
                        request.addOption("--audio-format", "mp3");
                        request.addOption("--audio-quality", "0"); // 增加 MP3 取樣率/音質 (0 為最高品質)
                        request.addOption("-o", new File(downloadDir, cleanTitle + ".%(ext)s").getAbsolutePath());
                    } else {
                        request.addOption("-f", "bestvideo[ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a]/bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best");
                        request.addOption("--merge-output-format", "mp4");
                        request.addOption("-o", new File(downloadDir, cleanTitle + ".%(ext)s").getAbsolutePath());
                    }

                    JSObject initProgressObj = new JSObject();
                    initProgressObj.put("line", "正在解析並下載中...");
                    notifyListeners("downloadProgress", initProgressObj);

                    YoutubeDLResponse response = YoutubeDL.getInstance().execute(request, processId, (progress, etaInSeconds, line) -> {
                        JSObject progressObj = new JSObject();
                        progressObj.put("progress", (int) ((float) progress));
                        String displayLine = "下載中...";
                        String speedStr = "";
                        if (line != null && !line.isEmpty()) {
                            displayLine = line.trim();
                            // [download]   1.3% of 10.00MiB at  2.50MiB/s ETA 00:03
                            java.util.regex.Matcher m = java.util.regex.Pattern.compile("at\\s+([0-9.]+[a-zA-Z]+/s)").matcher(displayLine);
                            if (m.find()) {
                                speedStr = m.group(1);
                            }
                        }
                        progressObj.put("line", displayLine);
                        progressObj.put("speed", speedStr);
                        notifyListeners("downloadProgress", progressObj);
                        return kotlin.Unit.INSTANCE;
                    });

                    // 找到 yt-dlp 實際輸出的檔案
                    String expectedExt = (isMp3 != null && isMp3) ? "mp3" : "mp4";
                    finalFile = new File(downloadDir, cleanTitle + "." + expectedExt);
                    finalExt = expectedExt;
                    
                    // yt-dlp 有時會產生不同的副檔名，掃描目錄找到它
                    final String searchPrefix = cleanTitle;
                    if (!finalFile.exists()) {
                        File[] candidates = downloadDir.listFiles((dir, name) -> name.startsWith(searchPrefix) && !name.contains("_temp"));
                        if (candidates != null && candidates.length > 0) {
                            finalFile = candidates[0];
                            String fname = finalFile.getName();
                            int dotIdx = fname.lastIndexOf('.');
                            if (dotIdx > 0) {
                                finalExt = fname.substring(dotIdx + 1);
                            }
                        }
                    }

                    if (finalFile == null || !finalFile.exists()) {
                        throw new Exception("下載完成但找不到輸出檔案");
                    }

                    JSObject processObj = new JSObject();
                    processObj.put("line", "正在儲存至相簿...");
                    notifyListeners("downloadProgress", processObj);
                }

                JSObject ret = new JSObject();
                ret.put("success", true);
                if (!videoTitle.isEmpty()) {
                    ret.put("title", videoTitle);
                }
                if (!pubTimeStr.isEmpty()) {
                    ret.put("publishTimeStr", pubTimeStr);
                }
                if (!channelPrefix.isEmpty()) {
                    ret.put("channelPrefix", channelPrefix);
                }

                // Move to MediaStore
                android.content.ContentValues values = new android.content.ContentValues();
                android.net.Uri contentUri;
                String baseRelPath = (finalExt.equals("mp3")) ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES;
                String fullRelPath = cleanSubFolder.isEmpty() ? baseRelPath : (baseRelPath + "/" + cleanSubFolder);

                if (finalExt.equals("mp3")) {
                    values.put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, finalFile.getName());
                    values.put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg");
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        values.put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, fullRelPath);
                    }
                    contentUri = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                } else {
                    values.put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, finalFile.getName());
                    if (finalExt.equals("webm")) values.put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/webm");
                    else if (finalExt.equals("mkv")) values.put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/x-matroska");
                    else values.put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                    
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        values.put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, fullRelPath);
                    }
                    contentUri = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                }
                
                // API 28 以下沒有 RELATIVE_PATH，經 MediaStore 寫入的位置與子資料夾都不受控，改為直接寫檔
                android.net.Uri uri = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? getContext().getContentResolver().insert(contentUri, values)
                        : null;
                if (uri != null) {
                    try (java.io.OutputStream out = getContext().getContentResolver().openOutputStream(uri);
                         java.io.InputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(finalFile), 8 * 1024 * 1024)) {
                        byte[] buffer = new byte[8 * 1024 * 1024]; // 8MB buffer
                        int length;
                        while ((length = in.read(buffer)) > 0) {
                            out.write(buffer, 0, length);
                        }
                    }
                    ret.put("path", (isMp3 != null && isMp3) ? "「Music/" + (cleanSubFolder.isEmpty() ? "" : cleanSubFolder + "/") + "」資料夾中" : "「Movies/" + (cleanSubFolder.isEmpty() ? "" : cleanSubFolder + "/") + "」資料夾中");
                    ret.put("mediaUri", uri.toString());
                } else {
                    File basePublicDir = Environment.getExternalStoragePublicDirectory((isMp3 != null && isMp3) ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES);
                    File targetPublicDir = cleanSubFolder.isEmpty() ? basePublicDir : new File(basePublicDir, cleanSubFolder);
                    if (!targetPublicDir.exists()) targetPublicDir.mkdirs();

                    File destFile = new File(targetPublicDir, finalFile.getName());
                    try (java.io.InputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(finalFile), 8 * 1024 * 1024);
                         java.io.OutputStream out = new java.io.FileOutputStream(destFile)) {
                        byte[] buffer = new byte[8 * 1024 * 1024]; // 8MB buffer
                        int length;
                        while ((length = in.read(buffer)) > 0) {
                            out.write(buffer, 0, length);
                        }
                    }
                    ret.put("path", destFile.getAbsolutePath());
                    uri = scanIntoMediaStore(destFile);
                    ret.put("mediaUri", (uri != null ? uri : android.net.Uri.fromFile(destFile)).toString());
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        String base = finalExt.equals("mp3") ? "Music/" : "Movies/";
                        ret.put("path", "「" + base + (cleanSubFolder.isEmpty() ? "" : cleanSubFolder + "/") + "」資料夾中");
                    }
                }
                long fileSizeBytes = finalFile.length();
                ret.put("fileSizeBytes", fileSizeBytes);
                finalFile.delete();
                ret.put("timeTaken", 0);
                
                try {
                    android.media.MediaMetadataRetriever retriever = new android.media.MediaMetadataRetriever();
                    if (uri != null) {
                        retriever.setDataSource(getContext(), uri);
                    } else if (ret.has("path") && ret.getString("path").startsWith("/")) {
                        retriever.setDataSource(ret.getString("path"));
                    }
                    
                    if (isMp3 != null && isMp3) {
                        String bitrateStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE);
                        if (bitrateStr != null) {
                            int bitrateBps = Integer.parseInt(bitrateStr);
                            int kbps = Math.round(bitrateBps / 1000f);
                            ret.put("quality", kbps + " kbps");
                        } else {
                            ret.put("quality", "高音質");
                        }
                    } else {
                        String heightStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
                        String q = "";
                        if (heightStr != null) {
                            int height = Integer.parseInt(heightStr);
                            if (height >= 2160) q = "4K";
                            else if (height >= 1080) q = "1080p";
                            else if (height >= 720) q = "720p";
                            else if (height >= 480) q = "480p";
                            else q = height + "p";
                        }
                        
                        android.media.MediaExtractor extractor = new android.media.MediaExtractor();
                        try {
                            if (ret.has("mediaUri")) {
                                android.net.Uri mediaUri = android.net.Uri.parse(ret.getString("mediaUri"));
                                extractor.setDataSource(getContext(), mediaUri, null);
                            } else if (ret.has("path") && ret.getString("path").startsWith("/")) {
                                extractor.setDataSource(ret.getString("path"));
                            }
                            for (int i = 0; i < extractor.getTrackCount(); i++) {
                                android.media.MediaFormat format = extractor.getTrackFormat(i);
                                String mime = format.getString(android.media.MediaFormat.KEY_MIME);
                                if (mime != null && mime.startsWith("video/")) {
                                    String codecName = mime.replace("video/", "").toUpperCase();
                                    if (mime.contains("avc")) codecName = "H.264";
                                    else if (mime.contains("hevc")) codecName = "H.265";
                                    else if (mime.contains("vp9")) codecName = "VP9";
                                    else if (mime.contains("av01")) codecName = "AV1";
                                    q = q + (q.isEmpty() ? "" : " ") + codecName;
                                    break;
                                }
                            }
                            extractor.release();
                        } catch (Exception ignored) {}
                        
                        ret.put("quality", q);
                    }
                    retriever.release();
                } catch (Exception e) {
                    Log.w(TAG, "Failed to extract metadata", e);
                }
                call.resolve(ret);

            } catch (Exception e) {
                Log.e(TAG, "failed to download", e);
                call.reject(e.getMessage());
            } finally {
                android.content.Intent stopIntent = new android.content.Intent(getContext(), KeepAliveService.class);
                stopIntent.setAction("STOP");
                getContext().startService(stopIntent);
            }
        }).start();
    }

    /**
     * 判斷例外是否為 YouTube 的 bot 驗證（「Sign in to confirm you’re not a bot」）。
     * 比對規則與前端 downloadErrors.ts 的 BOT_CHECK_ERRORS 一致：
     * 不分大小寫，並把 YouTube 文案的彎引號（’ ‘）統一為直引號後再比對。
     */
    private static boolean isBotCheckError(Throwable e) {
        String msg = e == null ? null : e.getMessage();
        if (msg == null) return false;
        String normalized = msg.toLowerCase(java.util.Locale.ROOT)
                .replace('’', '\'')
                .replace('‘', '\'');
        return normalized.contains("sign in to confirm you're not a bot");
    }

    private java.util.Map<String, CronetDownloader> activeDownloaders = new java.util.concurrent.ConcurrentHashMap<>();
    private FFmpegHelper avd_ffmpeg;

    private void downloadSync(CronetDownloader downloader, String url, java.util.Map<String, String> headers, File dest, String msg, String processId) throws Exception {
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final Exception[] err = new Exception[1];
        
        downloader.download(url, headers, dest, new CronetDownloader.DownloadCallback() {
            @Override
            public void onProgress(int percent, String speedStr) {
                JSObject progressObj = new JSObject();
                progressObj.put("progress", percent);
                String displayMsg = msg;
                if (speedStr != null && !speedStr.isEmpty()) {
                    displayMsg = msg + " (" + speedStr + ")";
                }
                progressObj.put("line", displayMsg);
                notifyListeners("downloadProgress", progressObj);
            }
            @Override
            public void onSuccess(File downloadedFile) {
                latch.countDown();
            }
            @Override
            public void onError(Exception e) {
                err[0] = e;
                latch.countDown();
            }
        });
        latch.await();
        if (err[0] != null) {
            throw err[0];
        }
    }

    @PluginMethod
    public void cancelDownload(PluginCall call) {
        String processId = call.getString("processId", "avd_download");
        try {
            YoutubeDL.getInstance().destroyProcessById(processId);
            CronetDownloader downloader = activeDownloaders.remove(processId);
            if (downloader != null) {
                downloader.cancel();
            }
            if (avd_ffmpeg != null) {
                avd_ffmpeg.cancel();
            }
            Log.d(TAG, "Download cancelled by user");
            // 通知前端：下載已被中止
            JSObject cancelObj = new JSObject();
            cancelObj.put("cancelled", true);
            cancelObj.put("line", "已中止下載");
            notifyListeners("downloadProgress", cancelObj);
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "Failed to cancel download", e);
            call.reject(e.getMessage());
        }
    }

    @PluginMethod
    public void playVideo(PluginCall call) {
        String uriString = call.getString("uri");
        if (uriString == null || uriString.isEmpty()) {
            call.reject("Must provide a uri");
            return;
        }
        try {
            // 播放互斥：交給 VLC 之前，先停掉本 App 正在播的電台或 MP3／MP4
            RadioPlaybackService.stopIfPlaying(getContext());
            android.net.Uri uri = android.net.Uri.parse(uriString);
            String mimeType = call.getString("mimeType", "video/*");
            android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mimeType);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
            intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getContext().startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "Failed to play video", e);
            call.reject(e.getMessage());
        }
    }

    @PluginMethod
    public void isTvDevice(PluginCall call) {
        JSObject ret = new JSObject();
        boolean isTv = false;
        try {
            android.app.UiModeManager uiModeManager = (android.app.UiModeManager) getContext().getSystemService(android.content.Context.UI_MODE_SERVICE);
            if (uiModeManager != null && uiModeManager.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) {
                isTv = true;
            } else if (getContext().getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                    || getContext().getPackageManager().hasSystemFeature("android.hardware.type.television")) {
                isTv = true;
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to check if TV device", e);
        }
        ret.put("isTv", isTv);
        call.resolve(ret);
    }

    @PluginMethod
    public void uploadToGoogleDrive(PluginCall call) {
        String uriString = call.getString("uri");
        if (uriString == null || uriString.isEmpty()) {
            call.reject("Must provide a uri");
            return;
        }
        try {
            android.net.Uri uri = android.net.Uri.parse(uriString);
            String mimeType = call.getString("mimeType", "*/*");
            
            android.content.Intent shareIntent = new android.content.Intent(android.content.Intent.ACTION_SEND);
            shareIntent.setType(mimeType);
            shareIntent.putExtra(android.content.Intent.EXTRA_STREAM, uri);
            shareIntent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            shareIntent.setPackage("com.google.android.apps.docs");
            shareIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            
            try {
                getContext().startActivity(shareIntent);
            } catch (Exception e) {
                // Fallback to chooser if direct package fails
                android.content.Intent fallbackIntent = new android.content.Intent(android.content.Intent.ACTION_SEND);
                fallbackIntent.setType(mimeType);
                fallbackIntent.putExtra(android.content.Intent.EXTRA_STREAM, uri);
                fallbackIntent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                android.content.Intent chooser = android.content.Intent.createChooser(fallbackIntent, "儲存至 Google 雲端硬碟");
                chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(chooser);
            }
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "Failed to upload to Google Drive", e);
            call.reject(e.getMessage());
        }
    }

    @PluginMethod
    public void directUploadToDrive(PluginCall call) {
        String uriString = call.getString("uri");
        String rawFileName = call.getString("fileName");
        String mimeType = call.getString("mimeType", "*/*");
        String accessToken = call.getString("accessToken");
        Integer taskId = call.getInt("taskId", 0);

        if (uriString == null || accessToken == null || accessToken.isEmpty()) {
            call.reject("必須提供 uri 與 AccessToken");
            return;
        }

        new Thread(() -> {
            try {
                android.net.Uri uri = android.net.Uri.parse(uriString);
                android.content.ContentResolver resolver = getContext().getContentResolver();
                
                long fileSize = 0;
                try (android.content.res.AssetFileDescriptor afd = resolver.openAssetFileDescriptor(uri, "r")) {
                    if (afd != null) {
                        fileSize = afd.getLength();
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Could not determine file size", e);
                }

                String finalFileName = rawFileName;
                if (finalFileName == null || finalFileName.isEmpty()) {
                    finalFileName = "AVD_Download_" + System.currentTimeMillis() + (mimeType.contains("audio") ? ".mp3" : ".mp4");
                }

                // Step 1: Initiate Resumable Upload Session
                java.net.URL initUrl = new java.net.URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable");
                java.net.HttpURLConnection initConn = (java.net.HttpURLConnection) initUrl.openConnection();
                initConn.setRequestMethod("POST");
                initConn.setDoOutput(true);
                initConn.setRequestProperty("Authorization", "Bearer " + accessToken);
                initConn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                if (fileSize > 0) {
                    initConn.setRequestProperty("X-Upload-Content-Length", String.valueOf(fileSize));
                }
                initConn.setRequestProperty("X-Upload-Content-Type", mimeType);

                String jsonBody = "{\"name\":\"" + finalFileName.replace("\"", "\\\"") + "\"}";
                try (java.io.OutputStream os = initConn.getOutputStream()) {
                    os.write(jsonBody.getBytes("UTF-8"));
                }

                int responseCode = initConn.getResponseCode();
                if (responseCode != 200) {
                    try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(initConn.getErrorStream()))) {
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        call.reject("Google 雲端驗證失敗 (" + responseCode + "): " + sb.toString());
                    }
                    return;
                }

                String uploadUrl = initConn.getHeaderField("Location");
                if (uploadUrl == null) {
                    call.reject("無法建立雲端上傳 Session URL");
                    return;
                }

                // Step 2: Stream File Content with Real-Time Progress
                java.net.URL uploadSessionUrl = new java.net.URL(uploadUrl);
                java.net.HttpURLConnection uploadConn = (java.net.HttpURLConnection) uploadSessionUrl.openConnection();
                uploadConn.setRequestMethod("PUT");
                uploadConn.setDoOutput(true);
                uploadConn.setRequestProperty("Content-Type", mimeType);
                if (fileSize > 0) {
                    uploadConn.setRequestProperty("Content-Length", String.valueOf(fileSize));
                }

                try (java.io.InputStream in = resolver.openInputStream(uri);
                     java.io.OutputStream out = uploadConn.getOutputStream()) {
                    byte[] buffer = new byte[64 * 1024]; // 64KB chunks
                    int bytesRead;
                    long totalBytesRead = 0;
                    long lastProgressTime = 0;

                    while ((bytesRead = in.read(buffer)) != -1) {
                        out.write(buffer, 0, bytesRead);
                        totalBytesRead += bytesRead;

                        long now = System.currentTimeMillis();
                        if (now - lastProgressTime > 250 || totalBytesRead == fileSize) {
                            lastProgressTime = now;
                            float progressPercent = (fileSize > 0) ? ((float) totalBytesRead / fileSize) * 100f : 0;
                            JSObject progressObj = new JSObject();
                            progressObj.put("taskId", taskId);
                            progressObj.put("progress", Math.round(progressPercent));
                            progressObj.put("bytesSent", totalBytesRead);
                            progressObj.put("totalBytes", fileSize);
                            notifyListeners("driveUploadProgress", progressObj);
                        }
                    }
                }

                int uploadResponseCode = uploadConn.getResponseCode();
                if (uploadResponseCode == 200 || uploadResponseCode == 201) {
                    JSObject ret = new JSObject();
                    ret.put("success", true);
                    ret.put("taskId", taskId);
                    call.resolve(ret);
                } else {
                    try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(uploadConn.getErrorStream()))) {
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        call.reject("雲端上傳失敗 (" + uploadResponseCode + "): " + sb.toString());
                    }
                }

            } catch (Exception e) {
                Log.e(TAG, "Direct upload to drive failed", e);
                call.reject(e.getMessage());
            }
        }).start();
    }

    @PluginMethod
    public void deleteMediaFile(PluginCall call) {
        String uriString = call.getString("uri");
        String pathString = call.getString("path");
        try {
            boolean deleted = false;
            if (uriString != null && !uriString.isEmpty() && uriString.startsWith("content://")) {
                android.net.Uri uri = android.net.Uri.parse(uriString);
                int rows = getContext().getContentResolver().delete(uri, null, null);
                if (rows > 0) deleted = true;
            }
            if (!deleted && pathString != null && !pathString.isEmpty()) {
                File file = new File(pathString);
                if (file.exists()) {
                    deleted = file.delete();
                }
            }
            JSObject ret = new JSObject();
            ret.put("success", deleted);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "Failed to delete file", e);
            call.reject(e.getMessage());
        }
    }

    @PluginMethod
    public void downloadUpdateFile(PluginCall call) {
        String urlString = call.getString("url");
        String fileName = call.getString("fileName", "AVD_update.apk");

        if (urlString == null || urlString.isEmpty()) {
            call.reject("Must provide download URL");
            return;
        }

        new Thread(() -> {
            try {
                File dir = getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) {
                    dir = getContext().getCacheDir();
                }
                File targetFile = new File(dir, fileName);
                if (targetFile.exists()) {
                    targetFile.delete();
                }

                java.net.URL url = new java.net.URL(urlString);
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.connect();

                // 處理手動轉址 (GitHub Releases 通常會轉址到 AWS S3 / Objects)
                int status = conn.getResponseCode();
                if (status == java.net.HttpURLConnection.HTTP_MOVED_TEMP || 
                    status == java.net.HttpURLConnection.HTTP_MOVED_PERM || 
                    status == 307 || status == 308) {
                    String newUrl = conn.getHeaderField("Location");
                    conn = (java.net.HttpURLConnection) new java.net.URL(newUrl).openConnection();
                    conn.connect();
                }

                long totalBytes = conn.getContentLengthLong();
                java.io.InputStream in = conn.getInputStream();
                java.io.FileOutputStream out = new java.io.FileOutputStream(targetFile);

                byte[] buffer = new byte[8192];
                long downloadedBytes = 0;
                int bytesRead;
                long lastProgressTime = 0;

                while ((bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                    downloadedBytes += bytesRead;

                    long now = System.currentTimeMillis();
                    if (now - lastProgressTime > 100 || downloadedBytes == totalBytes) {
                        lastProgressTime = now;
                        int percent = totalBytes > 0 ? (int) ((downloadedBytes * 100) / totalBytes) : 0;
                        JSObject progress = new JSObject();
                        progress.put("percent", percent);
                        progress.put("downloadedBytes", downloadedBytes);
                        progress.put("totalBytes", totalBytes);
                        notifyListeners("updateDownloadProgress", progress);
                    }
                }

                out.flush();
                out.close();
                in.close();
                conn.disconnect();

                JSObject ret = new JSObject();
                ret.put("success", true);
                ret.put("filePath", targetFile.getAbsolutePath());
                call.resolve(ret);

            } catch (Exception e) {
                Log.e(TAG, "Failed to download update file", e);
                call.reject("下載更新檔失敗: " + e.getMessage());
            }
        }).start();
    }

    @PluginMethod
    public void installApk(PluginCall call) {
        String filePath = call.getString("filePath");
        if (filePath == null || filePath.isEmpty()) {
            call.reject("Must provide filePath");
            return;
        }

        try {
            File apkFile = new File(filePath);
            if (!apkFile.exists()) {
                call.reject("APK file does not exist: " + filePath);
                return;
            }

            Context context = getContext();
            android.net.Uri apkUri = androidx.core.content.FileProvider.getUriForFile(
                context,
                context.getPackageName() + ".fileprovider",
                apkFile
            );

            android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);

            context.startActivity(intent);

            JSObject ret = new JSObject();
            ret.put("success", true);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "Failed to install APK", e);
            call.reject("喚起安裝失敗: " + e.getMessage());
        }
    }

    // ================= 早報鬧鐘 =================
    //
    // 設定的權威來源在原生端（見 config-persistence 規格的「原生端為權威來源的設定」）：
    // 鬧鐘必須在 WebView 未執行時響，而前端的儲存埠此時讀不到。前端因此不持有副本，
    // 每次開啟設定介面都經這些方法回來讀。

    @PluginMethod
    public void getRadioAlarmConfig(PluginCall call) {
        try {
            RadioAlarmConfig config = new RadioAlarmStore(getContext()).getConfig();
            call.resolve(configToJs(config));
        } catch (Exception e) {
            Log.e(TAG, "getRadioAlarmConfig failed", e);
            call.reject("讀取早報鬧鐘設定失敗: " + e.getMessage());
        }
    }

    @PluginMethod
    public void setRadioAlarmConfig(PluginCall call) {
        try {
            JSONObject root = new JSONObject();
            root.put("schemaVersion", RadioAlarmConfig.SCHEMA_VERSION);
            root.put("volumePercent", call.getInt("volumePercent",
                    RadioAlarmConstants.DEFAULT_VOLUME_PERCENT));
            root.put("fugleApiKey", call.getString("fugleApiKey", ""));
            root.put("ttsVoice", call.getString("ttsVoice", ""));
            root.put("ttsSpeechRate", call.getDouble("ttsSpeechRate", RadioAlarmConstants.DEFAULT_TTS_SPEECH_RATE));
            root.put("alarms", copyArray(call.getArray("alarms")));
            root.put("channels", copyArray(call.getArray("channels")));

            // 一律經 parseConfig 過濾：前端負責顯示拒絕的原因，這裡是最後一道防守，
            // 確保寫進持久化的內容必定可用（不合法的時間剔除、時長夾回範圍、
            // 本地檔案頻道的路徑必須在私有目錄之下）。
            RadioAlarmStore store = new RadioAlarmStore(getContext());
            RadioAlarmConfig config = store.parseConfig(root.toString());
            store.setConfig(config);

            // 設定變更 MUST 立即生效，不需重新啟動應用程式。
            RadioAlarmScheduler.rescheduleAll(getContext());

            // 播放進行中時音量比例也 MUST 立即生效，不重新開始播放
            if (RadioPlaybackService.isPlaying()) {
                Intent volume = new Intent(getContext(), RadioPlaybackService.class);
                volume.setAction(RadioPlaybackService.ACTION_SET_VOLUME);
                getContext().startService(volume);
            }

            call.resolve(configToJs(config));
        } catch (Exception e) {
            Log.e(TAG, "setRadioAlarmConfig failed", e);
            call.reject("寫入早報鬧鐘設定失敗: " + e.getMessage());
        }
    }

    @PluginMethod
    public void getRadioAlarmStatus(PluginCall call) {
        try {
            RadioAlarmStore store = new RadioAlarmStore(getContext());
            RadioAlarmConfig config = store.getConfig();

            JSObject ret = new JSObject();
            ret.put("nextTriggerAt", RadioAlarmSchedule.earliestNextTrigger(
                    config, System.currentTimeMillis(), java.util.TimeZone.getDefault()));
            ret.put("playing", RadioPlaybackService.isPlaying());
            ret.put("alarmAudioActive", RadioPlaybackService.isAlarmAudioActive());
            ret.put("playingChannelId", RadioPlaybackService.activeChannelId());
            ret.put("exactAlarmAllowed", RadioAlarmScheduler.canScheduleExactAlarms(getContext()));

            // 向系統回讀，而非回報我們自己記得的 —— 使用者擔心的正是「以為有、其實沒有」
            ret.put("registeredCount", RadioAlarmScheduler.registeredAlarmCount(getContext()));
            ret.put("systemNextAlarmAt", RadioAlarmScheduler.systemNextAlarmAt(getContext()));
            ret.put("systemNextAlarmIsOurs", RadioAlarmScheduler.systemNextAlarmIsOurs(getContext()));
            ret.put("selfTestAt", store.getSelfTestAt());
            ret.put("selfTestRegistered", RadioAlarmScheduler.isSelfTestRegistered(getContext()));
            ret.put("selfTestFiredAt", store.getSelfTestFiredAt());
            ret.put("notificationsGranted", hasNotificationPermission());
            ret.put("manufacturer", Build.MANUFACTURER == null ? "" : Build.MANUFACTURER);

            RadioAlarmStore.Result last = store.getLastResult();
            if (last == null) {
                ret.put("hasLastResult", false);
            } else {
                ret.put("hasLastResult", true);
                ret.put("lastResultTime", last.time);
                ret.put("lastResultSuccess", last.success);
                ret.put("lastResultMessage", last.message);
            }
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "getRadioAlarmStatus failed", e);
            call.reject("讀取早報鬧鐘狀態失敗: " + e.getMessage());
        }
    }

    /**
     * 試播：走與正式觸發**完全相同**的服務入口與來源解析，只有結束時間不同。
     * 分成兩條路徑是本功能最糟的失敗模式 —— 試播成功讓人放心，早上卻不會響。
     */
    @PluginMethod
    public void testRadioAlarm(PluginCall call) {
        try {
            long now = System.currentTimeMillis();
            Intent intent = new Intent(getContext(), RadioPlaybackService.class);
            intent.setAction(RadioPlaybackService.ACTION_START);
            intent.putExtra(RadioPlaybackService.EXTRA_MODE, RadioPlaybackService.MODE_TEST);
            intent.putExtra(RadioPlaybackService.EXTRA_CHANNEL_ID,
                    new RadioAlarmStore(getContext()).getConfig().defaultChannel().id);
            intent.putExtra(RadioPlaybackService.EXTRA_SCHEDULED_AT, now);
            intent.putExtra(RadioPlaybackService.EXTRA_END_AT, now + RadioAlarmConstants.TEST_PLAY_MS);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                getContext().startForegroundService(intent);
            } else {
                getContext().startService(intent);
            }

            JSObject ret = new JSObject();
            ret.put("started", true);
            ret.put("endAt", now + RadioAlarmConstants.TEST_PLAY_MS);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "testRadioAlarm failed", e);
            call.reject("試播失敗: " + e.getMessage());
        }
    }

    /**
     * 手動直播（「我現在就想聽」）。
     *
     * 與鬧鐘共用同一個服務與同一套來源解析，差別只有兩件事：走**媒體音量**
     * （鬧鐘能蓋過靜音是因為使用者要求被叫醒，手動按播放並沒有這個要求），
     * 以及長度為 LIVE_MAX_MS 的上限而非某一筆鬧鐘的時長。
     *
     * 這個功能刻意**不需要**先開啟鬧鐘總開關 —— 「現在想聽廣播」和「明天早上
     * 要被叫醒」是兩件事。
     */
    @PluginMethod
    public void playRadioLive(PluginCall call) {
        try {
            long now = System.currentTimeMillis();
            Intent intent = new Intent(getContext(), RadioPlaybackService.class);
            intent.setAction(RadioPlaybackService.ACTION_START);
            intent.putExtra(RadioPlaybackService.EXTRA_MODE, RadioPlaybackService.MODE_LIVE);
            // 找不到的頻道 id 由 channelById 落到預設頻道，這裡只負責把使用者的選擇傳過去
            intent.putExtra(RadioPlaybackService.EXTRA_CHANNEL_ID, call.getString("channelId", ""));
            intent.putExtra(RadioPlaybackService.EXTRA_SCHEDULED_AT, now);
            intent.putExtra(RadioPlaybackService.EXTRA_END_AT, now + RadioAlarmConstants.LIVE_MAX_MS);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                getContext().startForegroundService(intent);
            } else {
                getContext().startService(intent);
            }

            JSObject ret = new JSObject();
            ret.put("started", true);
            ret.put("endAt", now + RadioAlarmConstants.LIVE_MAX_MS);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "playRadioLive failed", e);
            call.reject("開始直播失敗: " + e.getMessage());
        }
    }

    /**
     * 自我測試：登錄一個兩分鐘後的一次性真鬧鐘。
     *
     * 存在的理由是**試播證明不了早上會響** —— 試播直接啟動播放服務，繞過
     * AlarmManager、接收器，以及「程序已被系統回收後再被叫醒」這一整段，
     * 而那正是使用者唯一真正擔心的部分。自我測試走與早上完全相同的路徑，
     * 使用者可以按完就把應用程式關掉，等它自己響。
     */
    @PluginMethod
    public void scheduleRadioAlarmSelfTest(PluginCall call) {
        try {
            long triggerAt = System.currentTimeMillis() + RadioAlarmConstants.SELF_TEST_DELAY_MS;
            boolean ok = RadioAlarmScheduler.scheduleSelfTest(getContext(), triggerAt);

            JSObject ret = new JSObject();
            ret.put("scheduled", ok);
            ret.put("triggerAt", ok ? triggerAt : -1L);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "scheduleRadioAlarmSelfTest failed", e);
            call.reject("登錄測試鬧鐘失敗: " + e.getMessage());
        }
    }

    @PluginMethod
    public void cancelRadioAlarmSelfTest(PluginCall call) {
        try {
            RadioAlarmScheduler.cancelSelfTest(getContext());
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "cancelRadioAlarmSelfTest failed", e);
            call.reject("取消測試鬧鐘失敗: " + e.getMessage());
        }
    }

    @PluginMethod
    public void stopRadioAlarm(PluginCall call) {
        try {
            Intent intent = new Intent(getContext(), RadioPlaybackService.class);
            intent.setAction(RadioPlaybackService.ACTION_STOP);
            getContext().startService(intent);
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "stopRadioAlarm failed", e);
            call.reject("停止播放失敗: " + e.getMessage());
        }
    }

    /**
     * 取走待寫入錯誤紀錄的失敗摘要。
     *
     * 失敗當下不直接寫紀錄：紀錄住在 WebView 的儲存中，而失敗發生時 WebView 多半
     * 沒有在跑。取走後即清除待寫標記，故同一筆 MUST NOT 被寫入兩次。
     */
    @PluginMethod
    public void consumeRadioAlarmJournal(PluginCall call) {
        try {
            RadioAlarmStore.Result pending = new RadioAlarmStore(getContext()).consumeJournal();
            JSObject ret = new JSObject();
            if (pending == null) {
                ret.put("hasEntry", false);
            } else {
                ret.put("hasEntry", true);
                ret.put("time", pending.time);
                ret.put("message", pending.message);
            }
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "consumeRadioAlarmJournal failed", e);
            call.reject("讀取早報鬧鐘失敗紀錄失敗: " + e.getMessage());
        }
    }

    /**
     * 本地檔案頻道的選檔：開系統選檔器（可多選，限音訊與影片），選完在背景把每個檔案
     * 複製進私有目錄，全部成功才回傳；任一個失敗就刪掉已複製的部分並拒絕，
     * MUST NOT 留下只有部分檔案的頻道（design.md D15）。
     *
     * 這裡只複製、不寫設定：頻道要不要成立由前端整包 setRadioAlarmConfig 決定，
     * 寫入失敗時前端負責呼叫 removeRadioAlarmChannelFiles 清掉副本。
     *
     * 帶 {@code channelId} 時是「加到既有頻道」（design.md D18）：副本寫進該頻道的資料夾、
     * 序號往後接；失敗時只刪這次新複製的檔，既有副本不動。前端寫回失敗時以
     * removeRadioAlarmFiles 清掉這批新副本。
     */
    @PluginMethod
    public void pickRadioAlarmFiles(PluginCall call) {
        String existing = call.getString("channelId", "");
        if (existing != null && !existing.trim().isEmpty() && !RadioAlarmFiles.isSafeChannelId(existing)) {
            call.reject("channelId 不合法");
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(call, intent, "radioAlarmFilesPicked");
        } catch (Exception e) {
            Log.e(TAG, "pickRadioAlarmFiles failed", e);
            call.reject("無法開啟選檔器: " + e.getMessage());
        }
    }

    @ActivityCallback
    private void radioAlarmFilesPicked(final PluginCall call, ActivityResult result) {
        if (call == null) return;

        final List<Uri> uris = new ArrayList<Uri>();
        Intent data = result == null ? null : result.getData();
        if (result != null && result.getResultCode() == android.app.Activity.RESULT_OK && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    if (uri != null) uris.add(uri);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        }

        if (uris.isEmpty()) {
            JSObject ret = new JSObject();
            ret.put("cancelled", true);
            ret.put("channelId", "");
            ret.put("files", new JSArray());
            call.resolve(ret);
            return;
        }

        copyIntoRadioChannel(call, uris, call.getString("channelId", ""));
    }

    /**
     * 列出手機上所有 mp3 與 mp4 供選檔清單使用（design.md D19）。
     *
     * {@code request}（預設 true）為 true 且尚未授權時先請求讀取媒體的權限；被拒也照常回傳
     * —— MediaStore 仍看得到本 App 自己下載的檔，清單不該因此打不開。從系統設定頁回來時
     * 前端以 {@code request:false} 重新整理，不再跳詢問。
     *
     * 已開「所有檔案存取權」時另併入完整掃描的結果（design.md D20）：有紀錄就用紀錄，
     * 沒有紀錄或 {@code rescan:true} 才走訪所有資料夾並記錄。此時不再請求讀取媒體的權限。
     */
    @PluginMethod
    public void listRadioMediaFiles(PluginCall call) {
        boolean request = Boolean.TRUE.equals(call.getBoolean("request", true));
        String alias = radioMediaPermissionAlias();
        if (request && !RadioMediaScanner.canScanAllFiles(getContext())
                && getPermissionState(alias) != PermissionState.GRANTED) {
            requestPermissionForAlias(alias, call, "radioMediaPermissionCallback");
            return;
        }
        resolveRadioMediaFiles(call);
    }

    @PermissionCallback
    private void radioMediaPermissionCallback(PluginCall call) {
        resolveRadioMediaFiles(call);
    }

    private static String radioMediaPermissionAlias() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ? "media" : "storage";
    }

    private void resolveRadioMediaFiles(final PluginCall call) {
        final Context context = getContext();
        final boolean rescan = Boolean.TRUE.equals(call.getBoolean("rescan", false));
        // 媒體多的手機查詢要一兩秒，不可在主執行緒
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    boolean fullAccess = RadioMediaScanner.canScanAllFiles(context);
                    RadioMediaScanner.Index index = fullAccess
                            ? RadioMediaScanner.loadOrScan(context, rescan) : null;
                    RadioMediaLibrary.ScanResult result = RadioMediaLibrary.scan(context, index);
                    JSArray files = new JSArray();
                    for (RadioMediaLibrary.Item it : result.items) {
                        JSObject item = new JSObject();
                        item.put("uri", it.uri);
                        item.put("displayName", it.displayName);
                        item.put("folder", it.folder);
                        item.put("kind", it.kind);
                        item.put("sizeBytes", it.sizeBytes);
                        item.put("modifiedAt", it.modifiedMs);
                        item.put("durationMs", it.durationMs);
                        files.put(item);
                    }
                    JSObject ret = new JSObject();
                    ret.put("files", files);
                    ret.put("truncated", result.truncated);
                    ret.put("audioGranted", RadioMediaLibrary.canReadAudio(context));
                    ret.put("videoGranted", RadioMediaLibrary.canReadVideo(context));
                    ret.put("fullAccess", fullAccess);
                    ret.put("scannedAt", index == null ? 0L : index.scannedAt);
                    call.resolve(ret);
                } catch (Exception e) {
                    Log.e(TAG, "listRadioMediaFiles failed", e);
                    call.reject("列出手機上的 mp3／mp4 失敗: " + e.getMessage());
                }
            }
        }, "radio-media-scan").start();
    }

    /**
     * 把選檔清單勾選的檔案複製進頻道（design.md D19）。與 {@link #pickRadioAlarmFiles} 共用
     * 同一段複製程式：不帶 channelId 建新頻道、帶 channelId 加到既有頻道，全有或全無照舊。
     * 只收 MediaStore 的 {@code content://media/} URI，以及完整掃描列出的 {@code file://} 路徑
     * （須在外部儲存區底下、副檔名為 mp3／mp4，design.md D20）—— 輸入來自 WebView，
     * 不讓它變成讀任意 URI 或任意檔案的通道。
     */
    @PluginMethod
    public void copyRadioAlarmMediaFiles(PluginCall call) {
        String existing = call.getString("channelId", "");
        if (existing != null && !existing.trim().isEmpty() && !RadioAlarmFiles.isSafeChannelId(existing)) {
            call.reject("channelId 不合法");
            return;
        }
        JSArray raw = call.getArray("uris");
        List<Uri> uris = new ArrayList<Uri>();
        List<String> storageRoots = null;
        try {
            for (int i = 0; raw != null && i < raw.length(); i++) {
                String value = raw.getString(i);
                if (RadioMediaLibrary.isMediaStoreUri(value)) {
                    uris.add(Uri.parse(value.trim()));
                    continue;
                }
                Uri parsed = value == null ? null : Uri.parse(value.trim());
                String path = parsed != null && "file".equals(parsed.getScheme()) ? parsed.getPath() : null;
                if (path == null) {
                    call.reject("只能加入手機媒體庫裡的檔案");
                    return;
                }
                if (storageRoots == null) storageRoots = RadioMediaScanner.storageRoots(getContext());
                File file = new File(path);
                if (!RadioMediaScanner.canScanAllFiles(getContext())
                        || !RadioMediaScanner.isAllowedFile(file, storageRoots)) {
                    call.reject("只能加入手機儲存空間裡的 mp3／mp4");
                    return;
                }
                uris.add(Uri.fromFile(file));
            }
        } catch (Exception e) {
            call.reject("檔案清單格式不正確");
            return;
        }
        if (uris.isEmpty()) {
            call.reject("沒有選取任何檔案");
            return;
        }
        copyIntoRadioChannel(call, uris, existing);
    }

    /** 開本 App 的系統設定頁（拒絕過兩次後系統不再跳詢問，只能在這裡開權限）。 */
    @PluginMethod
    public void openAppSettings(PluginCall call) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getContext().getPackageName(), null));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "openAppSettings failed", e);
            call.reject("無法開啟設定: " + e.getMessage());
        }
    }

    /**
     * 開「所有檔案存取權」的系統設定頁（design.md D20）。這個權限沒有執行期詢問，只能由使用者
     * 在設定裡手動開；API 29 以下沒有這個權限，退回本 App 的設定頁（開儲存權限）。
     */
    @PluginMethod
    public void openAllFilesAccessSettings(PluginCall call) {
        Context context = getContext();
        Uri pkg = Uri.fromParts("package", context.getPackageName(), null);
        Intent[] candidates = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? new Intent[]{
                        new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
                        new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)}
                : new Intent[]{new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)};
        Exception last = null;
        for (Intent intent : candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
                call.resolve();
                return;
            } catch (Exception e) {
                // 部分廠牌沒有「單一 App」那一頁，退到下一個
                last = e;
            }
        }
        Log.e(TAG, "openAllFilesAccessSettings failed", last);
        call.reject("無法開啟設定: " + (last == null ? "" : last.getMessage()));
    }

    /**
     * 把一批來源複製進頻道資料夾，全部成功才回傳（design.md D15／D18）。
     * requested 為空即新頻道；否則加到該頻道，失敗時只刪這次新複製的檔。
     */
    private void copyIntoRadioChannel(final PluginCall call, final List<Uri> uris, final String requested) {
        final Context context = getContext();
        final boolean append = requested != null && !requested.trim().isEmpty();
        final String channelId = append ? requested.trim() : RadioAlarmFiles.newChannelId();
        final File dir = RadioAlarmFiles.channelDir(context, channelId);
        if (dir == null) {
            call.reject("無法建立頻道資料夾");
            return;
        }

        // 複製可能要幾秒到幾十秒（影片檔），不可在主執行緒
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSArray files = new JSArray();
                List<String> copied = new ArrayList<String>();
                int start = append ? RadioAlarmFiles.nextIndex(dir) : 1;
                try {
                    for (int i = 0; i < uris.size(); i++) {
                        Uri uri = uris.get(i);
                        String displayName = RadioAlarmFiles.displayName(context.getContentResolver(), uri);
                        File copy = RadioAlarmFiles.copyInto(
                                context.getContentResolver(), uri, dir, start + i, displayName);
                        copied.add(copy.getAbsolutePath());
                        JSObject item = new JSObject();
                        item.put("path", copy.getAbsolutePath());
                        item.put("displayName", displayName);
                        files.put(item);
                    }
                    JSObject ret = new JSObject();
                    ret.put("cancelled", false);
                    ret.put("channelId", channelId);
                    ret.put("files", files);
                    call.resolve(ret);
                } catch (Exception e) {
                    Log.e(TAG, "copying picked files failed", e);
                    String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    if (append) {
                        // 加到既有頻道：只清這次新複製的（含寫到一半的那個），既有副本不動
                        RadioAlarmFiles.deleteFiles(context, channelId, copied);
                        RadioAlarmFiles.deleteFiles(context, channelId, partialCopy(dir, start + copied.size()));
                        call.reject("複製檔案失敗，未加入任何檔案: " + reason);
                    } else {
                        // 新頻道：整個頻道不建立，已複製的部分一併清掉
                        RadioAlarmFiles.deleteChannelDir(context, channelId);
                        call.reject("複製檔案失敗，未建立頻道: " + reason);
                    }
                }
            }
        }, "radio-alarm-copy").start();
    }

    /** 複製到一半失敗的那個檔（序號為 index 的副本）；copyInto 失敗時它可能已建立。 */
    private static List<String> partialCopy(File dir, int index) {
        List<String> paths = new ArrayList<String>();
        File[] children = dir.listFiles();
        if (children == null) return paths;
        for (File child : children) {
            if (RadioAlarmFiles.indexPrefix(child.getName()) == index) paths.add(child.getAbsolutePath());
        }
        return paths;
    }

    /**
     * 以目前設定的富果金鑰查一支股票（介面加入股票時取名稱與現價確認代號沒打錯）。
     * 走與鬧鐘觸發完全相同的查詢與解析；查不到不 reject，把原因放在回傳值讓介面顯示。
     */
    @PluginMethod
    public void lookupStock(final PluginCall call) {
        final String symbol = RadioAlarmConfig.normalizeStockSymbol(call.getString("symbol"));
        if (symbol == null) {
            call.reject("股票代號只能是 1 到 10 個英數字");
            return;
        }
        final String apiKey = new RadioAlarmStore(getContext()).getConfig().fugleApiKey;
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<RadioAlarmConfig.StockItem> one = new ArrayList<RadioAlarmConfig.StockItem>();
                one.add(new RadioAlarmConfig.StockItem(symbol, ""));
                FugleQuoteClient.StockQuote q = FugleQuoteClient.fetchAll(one, apiKey).get(0);
                JSObject ret = new JSObject();
                ret.put("ok", q.ok);
                ret.put("symbol", q.symbol);
                ret.put("name", q.ok ? q.name : "");
                ret.put("price", q.ok ? q.price : 0);
                ret.put("error", q.error);
                call.resolve(ret);
            }
        }, "radio-alarm-lookup").start();
    }

    /**
     * 以名稱（或代號片段）找股票：抓富果的上市＋上櫃股票清單（快取一天）後在本機比對，
     * 回傳最多 10 筆 { symbol, name }。沒有金鑰或抓不到清單時 ok=false 並附原因。
     */
    @PluginMethod
    public void searchStocks(final PluginCall call) {
        final String query = call.getString("query", "");
        if (query == null || query.trim().isEmpty()) {
            call.reject("請輸入名稱或代號");
            return;
        }
        final RadioAlarmStore store = new RadioAlarmStore(getContext());
        final String apiKey = store.getConfig().fugleApiKey;
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSObject ret = new JSObject();
                long now = System.currentTimeMillis();
                String cached = store.getFreshTickersJson(now);
                List<RadioAlarmConfig.StockItem> all;
                if (cached != null) {
                    all = FugleTickerSearch.parseCacheJson(cached);
                } else {
                    if (apiKey == null || apiKey.trim().isEmpty()) {
                        ret.put("ok", false);
                        ret.put("error", "尚未設定富果 API 金鑰，無法以名稱搜尋");
                        ret.put("matches", new JSArray());
                        call.resolve(ret);
                        return;
                    }
                    all = FugleTickerSearch.fetchAll(apiKey.trim());
                    if (all.isEmpty()) {
                        ret.put("ok", false);
                        ret.put("error", "抓不到富果的股票清單（請確認網路與金鑰）");
                        ret.put("matches", new JSArray());
                        call.resolve(ret);
                        return;
                    }
                    store.setTickersJson(FugleTickerSearch.mergeToCacheJson(all), now);
                }
                JSArray matches = new JSArray();
                for (RadioAlarmConfig.StockItem it : FugleTickerSearch.search(all, query)) {
                    JSObject item = new JSObject();
                    item.put("symbol", it.symbol);
                    item.put("name", it.name);
                    matches.put(item);
                }
                ret.put("ok", true);
                ret.put("error", "");
                ret.put("matches", matches);
                call.resolve(ret);
            }
        }, "radio-alarm-search").start();
    }

    /** 以指定聲音與語速試聽一句範例（媒體音量）。voice 為空即引擎預設。 */
    @PluginMethod
    public void previewTtsVoice(final PluginCall call) {
        String voice = call.getString("voice", "");
        double rate = call.getDouble("rate", RadioAlarmConstants.DEFAULT_TTS_SPEECH_RATE);
        RadioTts.preview(getContext(), voice == null ? "" : voice, rate, new RadioTts.PreviewCallback() {
            @Override
            public void onResult(String error) {
                if (error == null) {
                    call.resolve();
                } else {
                    call.reject(error);
                }
            }
        });
    }

    @PluginMethod
    public void stopTtsPreview(PluginCall call) {
        RadioTts.stopPreview();
        call.resolve();
    }

    /** 列出裝置文字轉語音引擎裡的中文聲音，供股票頻道選擇。 */
    @PluginMethod
    public void listTtsVoices(final PluginCall call) {
        RadioTts.listChineseVoices(getContext(), new RadioTts.VoicesCallback() {
            @Override
            public void onResult(List<RadioTts.VoiceInfo> voices, String error) {
                JSObject ret = new JSObject();
                JSArray arr = new JSArray();
                for (RadioTts.VoiceInfo v : voices) {
                    JSObject item = new JSObject();
                    item.put("name", v.name);
                    item.put("locale", v.locale);
                    item.put("quality", v.quality);
                    item.put("network", v.network);
                    arr.put(item);
                }
                ret.put("voices", arr);
                ret.put("error", error == null ? "" : error);
                call.resolve(ret);
            }
        });
    }

    /** 刪除某個本地檔案頻道的全部副本（頻道被移除時由前端呼叫）。 */
    @PluginMethod
    public void removeRadioAlarmChannelFiles(PluginCall call) {
        String channelId = call.getString("channelId");
        if (!RadioAlarmFiles.isSafeChannelId(channelId)) {
            call.reject("channelId 不合法");
            return;
        }
        try {
            boolean deleted = RadioAlarmFiles.deleteChannelDir(getContext(), channelId.trim());
            JSObject ret = new JSObject();
            ret.put("deleted", deleted);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "removeRadioAlarmChannelFiles failed", e);
            call.reject("刪除頻道檔案失敗: " + e.getMessage());
        }
    }

    /**
     * 刪除某個本地檔案頻道內的指定副本（移除單一檔案、或加入檔案後寫回失敗時清掉新副本；
     * design.md D18）。只刪落在該頻道資料夾下的路徑。
     */
    @PluginMethod
    public void removeRadioAlarmFiles(PluginCall call) {
        String channelId = call.getString("channelId");
        if (!RadioAlarmFiles.isSafeChannelId(channelId)) {
            call.reject("channelId 不合法");
            return;
        }
        try {
            List<String> paths = new ArrayList<String>();
            JSArray arr = call.getArray("paths");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String path = arr.optString(i, "");
                    if (!path.isEmpty()) paths.add(path);
                }
            }
            JSObject ret = new JSObject();
            ret.put("deleted", RadioAlarmFiles.deleteFiles(getContext(), channelId.trim(), paths));
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "removeRadioAlarmFiles failed", e);
            call.reject("刪除檔案失敗: " + e.getMessage());
        }
    }

    // ---- 車機藍牙（OpenSpec car-bluetooth-connect）----
    //
    // 選定的車機由原生端持有（CarBluetoothStore），理由與鬧鐘設定相同：鬧鐘響起前要連車機，
    // 那一刻 WebView 多半沒在執行。會阻塞的查詢與連線一律丟到背景執行緒再 resolve。

    @PluginMethod
    public void getCarBluetooth(final PluginCall call) {
        final Context context = getContext();
        final CarBluetoothStore.Device device = new CarBluetoothStore(context).get();
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean connected = device != null
                        && CarBluetooth.hasPermission(context)
                        && CarBluetooth.isConnected(context, device.address);
                call.resolve(carBluetoothState(context, device, connected));
            }
        }, "car-bt-state").start();
    }

    private static JSObject carBluetoothState(Context context, CarBluetoothStore.Device device, boolean connected) {
        JSObject ret = new JSObject();
        if (device == null) {
            ret.put("device", JSONObject.NULL);
        } else {
            JSObject d = new JSObject();
            d.put("address", device.address);
            d.put("name", device.name);
            ret.put("device", d);
        }
        ret.put("permissionGranted", CarBluetooth.hasPermission(context));
        ret.put("adapterOn", CarBluetooth.isAdapterOn(context));
        ret.put("connected", connected);
        ret.put("autoTapEnabled", CarBluetoothAutoTapService.isActive());
        return ret;
    }

    /** 列出已配對的藍牙裝置；API 31 起先要 BLUETOOTH_CONNECT。 */
    @PluginMethod
    public void listBondedBluetoothDevices(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && getPermissionState("bluetooth") != PermissionState.GRANTED) {
            requestPermissionForAlias("bluetooth", call, "carBluetoothPermissionCallback");
            return;
        }
        resolveBondedDevices(call);
    }

    @PermissionCallback
    private void carBluetoothPermissionCallback(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && getPermissionState("bluetooth") != PermissionState.GRANTED) {
            call.reject("未授予藍牙權限，無法列出已配對的裝置");
            return;
        }
        resolveBondedDevices(call);
    }

    private void resolveBondedDevices(PluginCall call) {
        try {
            JSArray devices = new JSArray();
            for (CarBluetooth.Device device : CarBluetooth.bondedDevices(getContext())) {
                JSObject d = new JSObject();
                d.put("address", device.address);
                d.put("name", device.name);
                d.put("kind", device.kind);
                devices.put(d);
            }
            JSObject ret = new JSObject();
            ret.put("adapterOn", CarBluetooth.isAdapterOn(getContext()));
            ret.put("devices", devices);
            call.resolve(ret);
        } catch (Exception e) {
            Log.e(TAG, "listBondedBluetoothDevices failed", e);
            call.reject("無法列出已配對的藍牙裝置: " + e.getMessage());
        }
    }

    /** 設定（address 非空）或清除（address 空）車機，回傳最新狀態。 */
    @PluginMethod
    public void setCarBluetooth(PluginCall call) {
        try {
            String address = call.getString("address", "");
            String name = call.getString("name", "");
            CarBluetoothStore store = new CarBluetoothStore(getContext());
            if (address == null || address.isEmpty()) {
                store.clear();
            } else {
                store.set(address, name);
            }
        } catch (Exception e) {
            Log.e(TAG, "setCarBluetooth failed", e);
            call.reject("無法儲存車機設定: " + e.getMessage());
            return;
        }
        getCarBluetooth(call);
    }

    /**
     * 手動連線選定的車機（不等待喚醒：已連著就回報，否則 NOT_CONNECTED）；前端依 outcome
     * 決定要不要開藍牙設定。
     */
    @PluginMethod
    public void connectCarBluetooth(final PluginCall call) {
        final Context context = getContext();
        final CarBluetoothStore.Device device = new CarBluetoothStore(context).get();
        new Thread(new Runnable() {
            @Override
            public void run() {
                long wait = CarBluetooth.manualWaitMs();
                CarBluetooth.Outcome outcome;
                try {
                    outcome = CarBluetooth.connect(context, device, wait);
                } catch (Exception e) {
                    Log.e(TAG, "connectCarBluetooth failed", e);
                    call.reject("連線車機時發生錯誤: " + e.getMessage());
                    return;
                }
                String name = device == null ? "" : device.name;
                JSObject ret = new JSObject();
                ret.put("outcome", carBluetoothOutcomeKey(outcome));
                ret.put("connected", outcome == CarBluetooth.Outcome.CONNECTED
                        || outcome == CarBluetooth.Outcome.ALREADY_CONNECTED);
                ret.put("message", wait <= 0 && outcome == CarBluetooth.Outcome.NOT_CONNECTED
                        ? CarBluetooth.describeHandoff(name)
                        : CarBluetooth.describe(outcome, name));
                call.resolve(ret);
            }
        }, "car-bt-connect").start();
    }

    private static String carBluetoothOutcomeKey(CarBluetooth.Outcome outcome) {
        switch (outcome) {
            case NO_DEVICE: return "noDevice";
            case NO_PERMISSION: return "noPermission";
            case ADAPTER_OFF: return "adapterOff";
            case ALREADY_CONNECTED: return "alreadyConnected";
            case CONNECTED: return "connected";
            default: return "notConnected";
        }
    }

    // ---- 車機連線排程 ----

    private JSObject carBluetoothScheduleState() {
        JSArray entries = new JSArray();
        for (CarBluetoothSchedule.Entry e : new CarBluetoothStore(getContext()).getSchedule()) {
            JSObject o = new JSObject();
            o.put("id", e.id);
            o.put("time", e.time);
            o.put("endTime", e.endTime);
            o.put("weekdays", e.weekdays);
            o.put("enabled", e.enabled);
            entries.put(o);
        }
        JSObject ret = new JSObject();
        ret.put("entries", entries);
        ret.put("nextTriggerAt", CarBluetoothScheduler.nextTriggerAt(getContext()));
        ret.put("activeUntil", CarBluetoothScheduler.activeUntil(getContext()));
        ret.put("connecting", CarBluetoothConnectService.isRunning());
        ret.put("exactAlarmAllowed", RadioAlarmScheduler.canScheduleExactAlarms(getContext()));
        return ret;
    }

    @PluginMethod
    public void getCarBluetoothSchedule(PluginCall call) {
        try {
            call.resolve(carBluetoothScheduleState());
        } catch (Exception e) {
            Log.e(TAG, "getCarBluetoothSchedule failed", e);
            call.reject("讀取車機連線排程失敗: " + e.getMessage());
        }
    }

    /** 整包寫回並重新登錄系統鬧鐘；原生端會過濾不合法項目，回傳過濾後的結果。 */
    @PluginMethod
    public void setCarBluetoothSchedule(PluginCall call) {
        try {
            JSArray incoming = call.getArray("entries");
            String json = incoming == null ? "[]" : incoming.toString();
            CarBluetoothStore store = new CarBluetoothStore(getContext());
            store.setSchedule(CarBluetoothSchedule.parse(json));
            // 儲存時若剛好落在區段內也立刻開始連線（使用者剛設好就期望生效）
            CarBluetoothScheduler.reschedule(getContext(), true);
            call.resolve(carBluetoothScheduleState());
        } catch (Exception e) {
            Log.e(TAG, "setCarBluetoothSchedule failed", e);
            call.reject("儲存車機連線排程失敗: " + e.getMessage());
        }
    }

    /** 退回用：開系統藍牙設定頁，使用者（或自動點選服務）點一下車機即可連線。 */
    @PluginMethod
    public void openBluetoothSettings(PluginCall call) {
        try {
            getContext().startActivity(CarBluetooth.settingsIntent(getContext()));
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "openBluetoothSettings failed", e);
            call.reject("無法開啟藍牙設定: " + e.getMessage());
        }
    }

    /** 前往系統無障礙設定開啟「自動點選車機」：先試本服務的詳細頁，ROM 不支援再開總表。 */
    @PluginMethod
    public void openCarAutoTapSettings(PluginCall call) {
        Context context = getContext();
        try {
            try {
                context.startActivity(CarBluetoothAutoTapService.serviceDetailsIntent(context));
            } catch (ActivityNotFoundException e) {
                context.startActivity(CarBluetoothAutoTapService.accessibilitySettingsIntent());
            }
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "openCarAutoTapSettings failed", e);
            call.reject("無法開啟無障礙設定: " + e.getMessage());
        }
    }

    @PluginMethod
    public void requestRadioAlarmNotificationPermission(PluginCall call) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            JSObject ret = new JSObject();
            ret.put("granted", true);
            call.resolve(ret);
            return;
        }
        if (getPermissionState("notifications") == PermissionState.GRANTED) {
            JSObject ret = new JSObject();
            ret.put("granted", true);
            call.resolve(ret);
            return;
        }
        requestPermissionForAlias("notifications", call, "radioAlarmNotificationCallback");
    }

    @PermissionCallback
    private void radioAlarmNotificationCallback(PluginCall call) {
        JSObject ret = new JSObject();
        ret.put("granted", getPermissionState("notifications") == PermissionState.GRANTED);
        call.resolve(ret);
    }

    /** 開啟系統的「鬧鐘與提醒」設定頁（API 31-32 的精確鬧鐘權限可被使用者關閉）。 */
    @PluginMethod
    public void openExactAlarmSettings(PluginCall call) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
                intent.setData(Uri.parse("package:" + getContext().getPackageName()));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(intent);
            }
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "openExactAlarmSettings failed", e);
            call.reject("無法開啟鬧鐘權限設定: " + e.getMessage());
        }
    }

    /**
     * 開啟電池最佳化的**清單**頁。
     *
     * 刻意不用會直接跳出請求對話框的 ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS ——
     * 那個動作需要另外宣告 REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 權限，為了一個提示
     * 而多要一個敏感權限並不划算。
     */
    @PluginMethod
    public void openBatteryOptimizationSettings(PluginCall call) {
        try {
            Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(intent);
            call.resolve();
        } catch (Exception e) {
            Log.e(TAG, "openBatteryOptimizationSettings failed", e);
            call.reject("無法開啟電池最佳化設定: " + e.getMessage());
        }
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        return getPermissionState("notifications") == PermissionState.GRANTED;
    }

    /** 把橋接過來的陣列逐項複製成 org.json 陣列（略過非物件項目）。 */
    private static JSONArray copyArray(JSArray incoming) {
        JSONArray out = new JSONArray();
        if (incoming == null) return out;
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject item = incoming.optJSONObject(i);
            if (item != null) out.put(item);
        }
        return out;
    }

    private JSObject configToJs(RadioAlarmConfig config) {
        JSObject ret = new JSObject();
        ret.put("schemaVersion", RadioAlarmConfig.SCHEMA_VERSION);
        ret.put("volumePercent", config.volumePercent);
        ret.put("fugleApiKey", config.fugleApiKey);
        ret.put("ttsVoice", config.ttsVoice);
        ret.put("ttsSpeechRate", config.ttsSpeechRate);

        JSArray channels = new JSArray();
        for (RadioAlarmConfig.Channel c : config.channels) {
            JSObject item = new JSObject();
            item.put("id", c.id);
            item.put("name", c.name);
            item.put("kind", c.kind);
            item.put("source", c.source);
            if (c.isLocalFile()) {
                JSArray files = new JSArray();
                for (RadioAlarmConfig.LocalFile f : c.files) {
                    JSObject fileItem = new JSObject();
                    fileItem.put("path", f.path);
                    fileItem.put("displayName", f.displayName);
                    files.put(fileItem);
                }
                item.put("files", files);
            }
            if (c.isStock()) {
                JSArray stocks = new JSArray();
                for (RadioAlarmConfig.StockItem st : c.stocks) {
                    JSObject stockItem = new JSObject();
                    stockItem.put("symbol", st.symbol);
                    stockItem.put("name", st.name);
                    stocks.put(stockItem);
                }
                item.put("stocks", stocks);
                item.put("pauseSeconds", c.pauseSeconds);
                item.put("roundPauseSeconds", c.roundPauseSeconds);
            }
            channels.put(item);
        }
        ret.put("channels", channels);

        JSArray alarms = new JSArray();
        for (RadioAlarmConfig.Alarm a : config.alarms) {
            JSObject item = new JSObject();
            item.put("id", a.id);
            item.put("time", a.time);
            item.put("weekdays", a.weekdays);
            item.put("channelId", a.channelId);
            item.put("durationMin", a.durationMin);
            item.put("enabled", a.enabled);
            alarms.put(item);
        }
        ret.put("alarms", alarms);
        return ret;
    }
}
