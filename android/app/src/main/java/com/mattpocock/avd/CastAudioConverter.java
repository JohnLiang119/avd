package com.mattpocock.avd;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.system.Os;
import android.system.StructStat;
import android.util.Log;

import com.yausername.ffmpeg.FFmpeg;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;

/**
 * 投放前把影片的聲音轉成 AAC（OpenSpec cast-audio-aac D3、D4）。
 *
 * 電視的 Cast 播放器不支援 E-AC-3／AC-3，投放後只有畫面。這裡用 App 內建的 ffmpeg（youtubedl-android 帶的）
 * 複製影像、只轉聲音，檢查無誤後取代原檔；無法覆寫原檔時把轉好的檔案留作快取，供這次投放使用。
 */
final class CastAudioConverter {

    private static final String TAG = "CastAudioConverter";
    private static final String PREFS = "cast_audio";
    /** 寫回原檔途中的記錄：原檔位置與轉好的暫存檔。寫完才清除，中斷時下次啟動補寫（D4）。 */
    private static final String KEY_PENDING_URI = "pendingUri";
    private static final String KEY_PENDING_FILE = "pendingFile";
    /** 無法覆寫原檔時保留的快取檔數量。 */
    private static final int CACHE_KEEP = 2;
    private static final int COPY_BUFFER = 1024 * 1024;
    /** 轉換期間讓 CPU 保持運作的上限；正常一兩分鐘就結束，上限只是防止忘記釋放。 */
    private static final long WAKE_LOCK_MAX_MS = 30 * 60_000L;
    /** 工作資料夾底下放快取的子資料夾。 */
    private static final String CACHE_DIR = "aac-cache";

    static final String PHASE_PREPARE = "prepare";
    static final String PHASE_CONVERT = "convert";
    static final String PHASE_SAVE = "save";

    interface Progress {
        /** percent 為 0–99；不明為 -1。 */
        void onProgress(String phase, int percent);
    }

    static final class Result {
        /** 要投放的位置：取代成功時是原檔，否則是快取檔。 */
        final Uri uri;
        final boolean replaced;

        Result(Uri uri, boolean replaced) {
            this.uri = uri;
            this.replaced = replaced;
        }
    }

    static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        final String code;

        Failure(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }
    }

    private static final Object STATE_LOCK = new Object();
    /** 寫回原檔與補寫共用：同一時間只有一個在寫。 */
    private static final Object REPLACE_LOCK = new Object();
    private static boolean busy;
    private static volatile Process process;
    private static volatile boolean cancelled;

    private CastAudioConverter() {
    }

    /** 讀取檔頭；不是 MP4、讀不懂或無法開啟時丟例外。 */
    static Mp4Audio.Info probe(Context context, Uri uri) throws IOException {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) throw new IOException("無法開啟檔案");
            try (FileInputStream in = new FileInputStream(pfd.getFileDescriptor())) {
                return Mp4Audio.probe(Mp4Audio.of(in.getChannel()));
            }
        }
    }

    /**
     * 這部影片先前轉好、但無法取代原檔而留下的快取；沒有回 null。
     * 原檔換過內容（大小或修改時間不同）就不算。
     */
    static Uri cachedFor(Context context, Uri uri) {
        Context app = context.getApplicationContext();
        try {
            File cached = cacheFile(app, uri);
            return cached.isFile() && cached.length() > 0 ? Uri.fromFile(cached) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static File cacheFile(Context app, Uri uri) throws Exception {
        long[] stat = stat(app, uri);
        return new File(new File(workDir(app), CACHE_DIR), AacConvert.cacheKey(uri.toString(), stat[0], stat[1]) + ".mp4");
    }

    /** 轉換；同時間只轉一部。阻塞到完成、失敗或取消。 */
    static Result convert(Context context, Uri uri, Progress progress) throws Failure {
        synchronized (STATE_LOCK) {
            if (busy) throw new Failure("BUSY", "正在轉換另一部影片，請稍候", null);
            busy = true;
            cancelled = false;
        }
        // 轉換要一兩分鐘，比多數手機的螢幕逾時還久：螢幕關了也要繼續轉
        PowerManager.WakeLock wakeLock = acquireWakeLock(context.getApplicationContext());
        try {
            return doConvert(context.getApplicationContext(), uri, progress);
        } finally {
            releaseWakeLock(wakeLock);
            process = null;
            synchronized (STATE_LOCK) {
                busy = false;
            }
        }
    }

    private static PowerManager.WakeLock acquireWakeLock(Context app) {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return null;
            PowerManager.WakeLock lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "avd::CastConvertWakeLock");
            lock.setReferenceCounted(false);
            lock.acquire(WAKE_LOCK_MAX_MS);
            return lock;
        } catch (Exception e) {
            Log.w(TAG, "無法取得 WakeLock", e);
            return null;
        }
    }

    private static void releaseWakeLock(PowerManager.WakeLock lock) {
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (Exception e) {
            Log.w(TAG, "釋放 WakeLock 失敗", e);
        }
    }

    static void cancel() {
        cancelled = true;
        Process p = process;
        if (p != null) p.destroy();
    }

    private static Result doConvert(Context app, Uri uri, Progress progress) throws Failure {
        progress.onProgress(PHASE_PREPARE, -1);
        resumePendingReplace(app); // 上次沒寫完的先補完，暫存檔才不會互相覆蓋

        Mp4Audio.Info before;
        long size;
        long modified;
        try {
            before = probe(app, uri);
            long[] stat = stat(app, uri);
            size = stat[0];
            modified = stat[1];
        } catch (Exception e) {
            throw new Failure("CONVERT_FAILED", "無法讀取影片：" + e.getMessage(), e);
        }
        if (!Mp4Audio.needsAacForTv(before.audioCodec)) return new Result(uri, true); // 已經不需要轉

        File work = workDir(app);
        File cacheDir = new File(work, CACHE_DIR);
        String key = AacConvert.cacheKey(uri.toString(), size, modified);
        File cached = new File(cacheDir, key + ".mp4");
        if (cached.isFile() && cached.length() > 0) {
            //noinspection ResultOfMethodCallIgnored
            cached.setLastModified(System.currentTimeMillis());
            Log.i(TAG, "使用先前轉好的快取：" + cached.getName());
            return new Result(Uri.fromFile(cached), false);
        }

        cleanWork(work, prefs(app).getString(KEY_PENDING_FILE, null));
        File input = directFile(app, uri);
        boolean copyInput = input == null;
        long need = AacConvert.requiredFreeBytes(size, copyInput);
        if (work.getUsableSpace() < need) {
            throw new Failure("NO_SPACE", "手機空間不足：轉換需要約 " + need / (1024 * 1024) + " MB 可用空間", null);
        }

        File copied = new File(work, "input-" + key + ".mp4");
        File output = new File(work, "converted-" + key + ".mp4");
        try {
            if (copyInput) {
                copyToFile(app, uri, copied);
                input = copied;
            }
            runFfmpeg(app, input, output, before.durationMs, progress);
            //noinspection ResultOfMethodCallIgnored
            copied.delete();

            Mp4Audio.Info after;
            try (FileInputStream in = new FileInputStream(output)) {
                after = Mp4Audio.probe(Mp4Audio.of(in.getChannel()));
            } catch (IOException e) {
                throw new Failure("CONVERT_FAILED", "轉換結果不正確：" + e.getMessage(), e);
            }
            String problem = AacConvert.outputProblem(before, after);
            if (problem != null) throw new Failure("CONVERT_FAILED", "轉換結果不正確：" + problem, null);
        } catch (Failure f) {
            // 還沒開始寫回原檔：暫存檔都可以刪
            //noinspection ResultOfMethodCallIgnored
            copied.delete();
            //noinspection ResultOfMethodCallIgnored
            output.delete();
            throw f;
        }

        progress.onProgress(PHASE_SAVE, -1);
        if (replaceOriginal(app, uri, output)) {
            Log.i(TAG, "已把聲音轉成 AAC 並取代原檔：" + uri);
            return new Result(uri, true);
        }
        // 無法覆寫原檔（不是這次安裝的 App 建立的檔案）：留作快取，供這次與之後投放
        //noinspection ResultOfMethodCallIgnored
        cacheDir.mkdirs();
        if (!output.renameTo(cached)) {
            //noinspection ResultOfMethodCallIgnored
            output.delete();
            throw new Failure("CONVERT_FAILED", "無法保存轉好的檔案", null);
        }
        pruneCache(cacheDir, cached);
        Log.i(TAG, "無法覆寫原檔，轉好的檔案留作快取：" + cached.getName());
        return new Result(Uri.fromFile(cached), false);
    }

    /** 檔案大小與修改時間（秒）。 */
    private static long[] stat(Context app, Uri uri) throws Exception {
        try (ParcelFileDescriptor pfd = app.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) throw new IOException("無法開啟檔案");
            StructStat st = Os.fstat(pfd.getFileDescriptor());
            return new long[]{st.st_size, st.st_mtime};
        }
    }

    /** App 自己的工作資料夾（外部儲存的私有區，空間較大；沒有時用內部儲存）。 */
    private static File workDir(Context app) {
        File base = app.getExternalFilesDir(null);
        if (base == null) base = app.getFilesDir();
        File dir = new File(base, "cast-convert");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    /** 清掉先前留下的暫存檔；等待補寫的那一個不能刪。快取在子資料夾，不受影響。 */
    private static void cleanWork(File work, String keepPath) {
        File[] files = work.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.isFile() || f.getAbsolutePath().equals(keepPath)) continue;
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** 原檔可以直接用路徑讀取時回傳它（ffmpeg 不必先複製一份）；不行回 null。 */
    private static File directFile(Context app, Uri uri) {
        String path = null;
        if ("file".equals(uri.getScheme())) {
            path = uri.getPath();
        } else {
            try (Cursor c = app.getContentResolver().query(
                    uri, new String[]{MediaStore.MediaColumns.DATA}, null, null, null)) {
                if (c != null && c.moveToFirst() && !c.isNull(0)) path = c.getString(0);
            } catch (Exception e) {
                Log.d(TAG, "查不到檔案路徑：" + e.getMessage());
            }
        }
        if (path == null || path.isEmpty()) return null;
        File f = new File(path);
        // canRead 在分區儲存下不一定準，實際讀一個位元組才算數
        try (FileInputStream in = new FileInputStream(f)) {
            return in.read() >= 0 ? f : null;
        } catch (Exception e) {
            Log.d(TAG, "無法直接讀取 " + path + "：" + e.getMessage());
            return null;
        }
    }

    private static void copyToFile(Context app, Uri uri, File dest) throws Failure {
        try (InputStream in = app.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new IOException("無法開啟檔案");
            copy(in, out, true);
        } catch (IOException | SecurityException e) {
            if (cancelled) throw new Failure("CANCELLED", "已取消轉換", e);
            throw new Failure("CONVERT_FAILED", "無法複製影片：" + e.getMessage(), e);
        }
    }

    private static void copy(InputStream in, OutputStream out, boolean cancellable) throws IOException {
        byte[] buffer = new byte[COPY_BUFFER];
        int n;
        while ((n = in.read(buffer)) > 0) {
            if (cancellable && cancelled) throw new IOException("已取消");
            out.write(buffer, 0, n);
        }
        out.flush();
    }

    private static void runFfmpeg(Context app, File input, File output, long durationMs, Progress progress)
            throws Failure {
        if (cancelled) throw new Failure("CANCELLED", "已取消轉換", null);
        try {
            FFmpeg.getInstance().init(app); // 已初始化時立即返回；確保相依函式庫已解開
        } catch (Exception e) {
            Log.w(TAG, "ffmpeg 初始化失敗：" + e);
        }
        File bin = new File(app.getApplicationInfo().nativeLibraryDir, "libffmpeg.so");
        if (!bin.isFile()) throw new Failure("CONVERT_FAILED", "找不到內建的 ffmpeg", null);
        File packages = new File(new File(app.getNoBackupFilesDir(), "youtubedl-android"), "packages");

        List<String> cmd = AacConvert.ffmpegArgs(bin.getAbsolutePath(), input.getAbsolutePath(),
                output.getAbsolutePath());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.environment().put("LD_LIBRARY_PATH", AacConvert.libraryPath(packages.getAbsolutePath()));
        pb.environment().put("TMPDIR", app.getCacheDir().getAbsolutePath());
        Log.i(TAG, "ffmpeg：" + input.getName() + " → " + output.getName());

        ArrayDeque<String> tail = new ArrayDeque<>();
        int exit;
        try {
            Process p = pb.start();
            process = p;
            if (cancelled) p.destroy();
            progress.onProgress(PHASE_CONVERT, AacConvert.percent(0, durationMs));
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int last = -2;
                while ((line = reader.readLine()) != null) {
                    long ms = AacConvert.progressTimeMs(line);
                    if (ms >= 0) {
                        int percent = AacConvert.percent(ms, durationMs);
                        if (percent != last) {
                            last = percent;
                            progress.onProgress(PHASE_CONVERT, percent);
                        }
                    } else if (!AacConvert.isProgressLine(line) && !line.trim().isEmpty()) {
                        tail.add(line.trim());
                        if (tail.size() > 12) tail.removeFirst();
                    }
                }
            }
            exit = p.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Process p = process;
            if (p != null) p.destroy();
            throw new Failure("CANCELLED", "已取消轉換", e);
        } catch (IOException e) {
            throw new Failure("CONVERT_FAILED", "無法執行 ffmpeg：" + e.getMessage(), e);
        } finally {
            process = null;
        }
        if (cancelled) throw new Failure("CANCELLED", "已取消轉換", null);
        if (exit != 0) {
            Log.e(TAG, "ffmpeg 結束碼 " + exit + "：" + tail);
            String reason = tail.isEmpty() ? "" : "：" + tail.getLast();
            throw new Failure("CONVERT_FAILED", "ffmpeg 轉換失敗（結束碼 " + exit + "）" + reason, null);
        }
    }

    private static SharedPreferences prefs(Context app) {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static void clearPending(SharedPreferences prefs) {
        prefs.edit().remove(KEY_PENDING_URI).remove(KEY_PENDING_FILE).commit();
    }

    /**
     * 把轉好的檔案寫回原檔的位置（網址不變，下載紀錄不必改）。
     *
     * @return true 已取代；false 無法開啟寫入，原檔完全沒有被更動
     * @throws Failure 寫到一半中斷：原檔已不完整，記錄與暫存檔保留，下次啟動時補寫
     */
    private static boolean replaceOriginal(Context app, Uri uri, File converted) throws Failure {
        synchronized (REPLACE_LOCK) {
            SharedPreferences prefs = prefs(app);
            // 先記下來再動原檔：「wt」一開啟就會清空原檔
            prefs.edit().putString(KEY_PENDING_URI, uri.toString())
                    .putString(KEY_PENDING_FILE, converted.getAbsolutePath()).commit();
            OutputStream out;
            try {
                out = app.getContentResolver().openOutputStream(uri, "wt");
                if (out == null) throw new FileNotFoundException("無法開啟寫入");
            } catch (Exception e) {
                clearPending(prefs);
                Log.w(TAG, "無法覆寫原檔：" + e);
                return false;
            }
            try (OutputStream o = out; InputStream in = new FileInputStream(converted)) {
                copy(in, o, false);
            } catch (IOException e) {
                throw new Failure("SAVE_INTERRUPTED",
                        "寫回原檔時中斷，下次開啟 App 會自動再寫一次（" + e.getMessage() + "）", e);
            }
            clearPending(prefs);
            //noinspection ResultOfMethodCallIgnored
            converted.delete();
            return true;
        }
    }

    /** 上次寫回原檔途中被中斷（App 被關閉、寫入失敗）：用保留的暫存檔再寫一次。沒有待辦時立即返回。 */
    static void resumePendingReplace(Context context) {
        Context app = context.getApplicationContext();
        synchronized (REPLACE_LOCK) {
            SharedPreferences prefs = prefs(app);
            String uriText = prefs.getString(KEY_PENDING_URI, null);
            String path = prefs.getString(KEY_PENDING_FILE, null);
            if (uriText == null || path == null) return;
            File converted = new File(path);
            if (!converted.isFile() || converted.length() == 0) {
                clearPending(prefs);
                return;
            }
            OutputStream out;
            try {
                out = app.getContentResolver().openOutputStream(Uri.parse(uriText), "wt");
                if (out == null) throw new FileNotFoundException("無法開啟寫入");
            } catch (Exception e) {
                // 原檔已被刪除或不能寫：沒有東西可以補
                Log.w(TAG, "無法補寫 " + uriText + "，放棄：" + e);
                clearPending(prefs);
                //noinspection ResultOfMethodCallIgnored
                converted.delete();
                return;
            }
            try (OutputStream o = out; InputStream in = new FileInputStream(converted)) {
                copy(in, o, false);
            } catch (IOException e) {
                Log.w(TAG, "補寫 " + uriText + " 失敗，下次再試", e);
                return;
            }
            clearPending(prefs);
            //noinspection ResultOfMethodCallIgnored
            converted.delete();
            Log.i(TAG, "已補寫上次沒寫完的影片：" + uriText);
        }
    }

    /** 快取只留最近用過的幾個。 */
    private static void pruneCache(File cacheDir, File keep) {
        File[] files = cacheDir.listFiles();
        if (files == null || files.length <= CACHE_KEEP) return;
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        int kept = 0;
        for (File f : files) {
            if (f.equals(keep) || kept < CACHE_KEEP - 1) {
                if (!f.equals(keep)) kept++;
                continue;
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }
}
