package com.mattpocock.avd;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.security.SecureRandom;

import fi.iki.elonen.NanoHTTPD;

/**
 * 投放用的串流伺服器：只提供「目前投放的那一個檔案」給電視讀取（design.md D5、proposal.md R4）。
 *
 * - 網址為 `/cast/<隨機權杖>/<檔名>`，其他路徑一律 404；換檔或停止投放後舊權杖立即失效。
 * - 支援 Range（回 206），電視快轉時會直接從中段讀取（可行性實測：`Range: bytes=5046272-`）。
 * - 不重用 {@link LocalFileServer}：那台伺服器會公開全部檔案清單，投放不需要、也不應連帶開啟。
 */
final class CastMediaServer extends NanoHTTPD {

    private static final String TAG = "CastMediaServer";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ContentResolver resolver;
    private volatile Uri mediaUri;
    private volatile String mediaPath;
    private volatile String mimeType;

    CastMediaServer(Context context) {
        super(0); // 由系統挑一個可用的埠
        this.resolver = context.getApplicationContext().getContentResolver();
    }

    /**
     * 設定要提供的檔案，回傳網址路徑（不含主機與埠）。
     * 每次呼叫都產生新權杖，先前的網址隨即失效。
     */
    String setMedia(Uri uri, String displayName, String mime) {
        byte[] token = new byte[16];
        RANDOM.nextBytes(token);
        StringBuilder hex = new StringBuilder();
        for (byte b : token) hex.append(String.format("%02x", b));
        String name = (displayName == null || displayName.trim().isEmpty()) ? "media" : displayName.trim();
        name = name.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (!name.contains(".")) name = name + "." + CastProtocol.extensionForMime(mime);
        String encoded;
        try {
            encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            encoded = "media." + CastProtocol.extensionForMime(mime);
        }
        this.mimeType = mime;
        this.mediaUri = uri;
        this.mediaPath = "/cast/" + hex + "/";
        return this.mediaPath + encoded;
    }

    void clearMedia() {
        mediaUri = null;
        mediaPath = null;
    }

    @Override
    public Response serve(IHTTPSession session) {
        String path = mediaPath;
        Uri uri = mediaUri;
        if (path == null || uri == null || !session.getUri().startsWith(path)) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not Found");
        }
        Method method = session.getMethod();
        if (method != Method.GET && method != Method.HEAD) {
            return newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "Method Not Allowed");
        }

        ParcelFileDescriptor pfd = null;
        try {
            pfd = resolver.openFileDescriptor(uri, "r");
            if (pfd == null) throw new IOException("無法開啟檔案");
            long length = pfd.getStatSize();
            if (length < 0) length = querySize(uri);
            String mime = mimeType != null ? mimeType : "application/octet-stream";

            long[] range = length > 0 ? CastProtocol.parseRange(session.getHeaders().get("range"), length) : null;
            if (range != null && range[0] < 0) {
                closeQuietly(pfd);
                Response r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, "");
                r.addHeader("Content-Range", "bytes */" + length);
                return withCommonHeaders(r);
            }

            FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
            long start = range == null ? 0 : range[0];
            long count = range == null ? length : range[1] - range[0] + 1;
            if (start > 0) fis.getChannel().position(start);
            InputStream body = new ClosingStream(fis, pfd);
            pfd = null; // 由 ClosingStream 在 NanoHTTPD 送完後關閉

            Response r;
            if (range == null) {
                r = length >= 0
                        ? newFixedLengthResponse(Response.Status.OK, mime, body, length)
                        : newChunkedResponse(Response.Status.OK, mime, body);
            } else {
                r = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, body, count);
                r.addHeader("Content-Range", "bytes " + range[0] + "-" + range[1] + "/" + length);
            }
            return withCommonHeaders(r);
        } catch (Exception e) {
            Log.e(TAG, "提供檔案失敗：" + uri, e);
            closeQuietly(pfd);
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Error");
        }
    }

    private Response withCommonHeaders(Response r) {
        r.addHeader("Accept-Ranges", "bytes");
        // 預設媒體接收器是網頁程式，部分格式的載入方式會檢查 CORS（design.md D5）
        r.addHeader("Access-Control-Allow-Origin", "*");
        r.addHeader("Cache-Control", "no-store");
        return r;
    }

    private long querySize(Uri uri) {
        try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getLong(0);
        } catch (Exception e) {
            Log.w(TAG, "查詢檔案大小失敗", e);
        }
        return -1;
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        if (pfd == null) return;
        try {
            pfd.close();
        } catch (IOException ignored) {
            // 已關閉
        }
    }

    /** 關閉串流時一併關閉檔案描述元，避免每次 Range 請求都洩漏一個 fd。 */
    private static final class ClosingStream extends FilterInputStream {
        private final ParcelFileDescriptor pfd;

        ClosingStream(InputStream in, ParcelFileDescriptor pfd) {
            super(in);
            this.pfd = pfd;
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                closeQuietly(pfd);
            }
        }
    }
}
