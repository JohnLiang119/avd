package com.mattpocock.avd;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.Map;

/**
 * Cronet 不可用時的下載備援（裝置沒有 Google Play 服務）。
 * 不依賴 Android API，可直接以 JVM 單元測試驗證。download() 會阻塞呼叫它的執行緒。
 */
class HttpDownloader {
    private volatile boolean canceled = false;

    void cancel() {
        canceled = true;
    }

    void download(String url, Map<String, String> headers, File destFile,
                  CronetDownloader.DownloadCallback callback) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(30_000);
            connection.setReadTimeout(60_000);
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    connection.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }

            int status = connection.getResponseCode();
            if (status >= 300) {
                throw new Exception("HTTP Error: " + status);
            }

            long total = connection.getContentLengthLong();
            long done = 0;
            long start = System.currentTimeMillis();
            long lastUpdate = 0;
            int lastPercent = -1;
            byte[] buffer = new byte[64 * 1024];
            try (InputStream in = connection.getInputStream();
                 OutputStream out = new FileOutputStream(destFile)) {
                int read;
                while (!canceled && (read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    done += read;
                    if (total <= 0) continue;
                    int percent = (int) ((done * 100) / total);
                    long now = System.currentTimeMillis();
                    if (percent != lastPercent || now - lastUpdate > 500) {
                        lastPercent = percent;
                        lastUpdate = now;
                        callback.onProgress(percent, speed(done, now - start));
                    }
                }
            }
            if (canceled) {
                throw new Exception("Download canceled");
            }
            if (total > 0 && done < total) {
                throw new Exception("下載不完整：" + done + " / " + total);
            }
            callback.onSuccess(destFile);
        } catch (Exception e) {
            callback.onError(e);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String speed(long bytes, long millis) {
        if (millis <= 0) return "";
        long bps = bytes * 1000 / millis;
        if (bps > 1024 * 1024) return String.format(Locale.US, "%.1f MB/s", bps / (1024.0 * 1024.0));
        if (bps > 1024) return String.format(Locale.US, "%.1f KB/s", bps / 1024.0);
        return bps + " B/s";
    }
}
