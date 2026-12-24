package com.mattpocock.avd.appupdate;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 自動更新的網路存取（OpenSpec app-auto-update D1）：條件式查詢最新 Release、下載 APK。只用 java.net。
 */
public final class UpdateHttp {

    private UpdateHttp() {
    }

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_JSON_BYTES = 1024 * 1024;

    /** 下載中途可被取消（JobService 被系統中止、服務停止）。 */
    public interface Cancel {
        boolean cancelled();
    }

    /** 查詢結果：notModified 時 body 為 null，沿用上次存下的 JSON。 */
    public static final class Latest {
        public final boolean notModified;
        public final String body;
        public final String etag;

        Latest(boolean notModified, String body, String etag) {
            this.notModified = notModified;
            this.body = body;
            this.etag = etag;
        }
    }

    /** 帶 If-None-Match 查詢；304 不計入 GitHub 未驗證的每小時次數上限。 */
    public static Latest fetchLatest(String etag) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(UpdateLogic.LATEST_RELEASE_API).openConnection();
        try {
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "AVD-AutoUpdate");
            if (etag != null && !etag.isEmpty()) c.setRequestProperty("If-None-Match", etag);
            int code = c.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return new Latest(true, null, etag);
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("GitHub 回應 " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_JSON_BYTES) throw new IOException("GitHub 回應過長");
                }
                return new Latest(false, new String(out.toByteArray(), StandardCharsets.UTF_8), c.getHeaderField("ETag"));
            }
        } finally {
            c.disconnect();
        }
    }

    /**
     * 下載到 dest：先寫 dest.part，大小與 expectedSize 相符（未知時 ≤0 不檢查）才改名。
     * 失敗或取消時刪掉暫存檔並丟 IOException。
     */
    public static void download(String url, File dest, long expectedSize, Cancel cancel) throws IOException {
        File part = new File(dest.getPath() + ".part");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "AVD-AutoUpdate");
            int code = c.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("下載回應 " + code);
            long total = 0;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel != null && cancel.cancelled()) throw new InterruptedIOException("下載已取消");
                    out.write(buf, 0, n);
                    total += n;
                }
            }
            if (expectedSize > 0 && total != expectedSize) {
                throw new IOException("下載大小不符：" + total + " / " + expectedSize);
            }
            if (dest.exists() && !dest.delete()) throw new IOException("無法覆蓋舊檔");
            if (!part.renameTo(dest)) throw new IOException("無法完成下載檔");
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        } finally {
            c.disconnect();
        }
    }
}
