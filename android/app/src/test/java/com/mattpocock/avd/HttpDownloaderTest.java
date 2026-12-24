package com.mattpocock.avd;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import fi.iki.elonen.NanoHTTPD;

import java.io.File;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.util.Collections;

public class HttpDownloaderTest {
    private static final byte[] BODY = "影片內容".getBytes();

    private NanoHTTPD server;
    private String base;
    private Exception error;
    private File success;
    private int lastPercent;

    private final CronetDownloader.DownloadCallback callback = new CronetDownloader.DownloadCallback() {
        @Override
        public void onProgress(int percent, String speedStr) {
            lastPercent = percent;
        }

        @Override
        public void onSuccess(File file) {
            success = file;
        }

        @Override
        public void onError(Exception e) {
            error = e;
        }
    };

    @Before
    public void start() throws Exception {
        server = new NanoHTTPD("127.0.0.1", 0) {
            @Override
            public Response serve(IHTTPSession session) {
                if (!"/ok".equals(session.getUri()) || !"ua".equals(session.getHeaders().get("user-agent"))) {
                    return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "no");
                }
                return newFixedLengthResponse(Response.Status.OK, "video/mp4",
                        new ByteArrayInputStream(BODY), BODY.length);
            }
        };
        server.start();
        base = "http://127.0.0.1:" + server.getListeningPort();
    }

    @After
    public void stop() {
        server.stop();
    }

    @Test
    public void downloadsFileWithHeaders() throws Exception {
        File dest = File.createTempFile("avd", ".bin");
        new HttpDownloader().download(base + "/ok",
                Collections.singletonMap("User-Agent", "ua"), dest, callback);
        assertNull(error);
        assertEquals(dest, success);
        assertEquals(100, lastPercent);
        assertArrayEquals(BODY, Files.readAllBytes(dest.toPath()));
    }

    @Test
    public void reportsHttpError() throws Exception {
        new HttpDownloader().download(base + "/missing", null, File.createTempFile("avd", ".bin"), callback);
        assertNotNull(error);
        assertNull(success);
    }

    @Test
    public void canceledDownloadReportsError() throws Exception {
        HttpDownloader downloader = new HttpDownloader();
        downloader.cancel();
        downloader.download(base + "/ok", Collections.singletonMap("User-Agent", "ua"),
                File.createTempFile("avd", ".bin"), callback);
        assertNotNull(error);
        assertNull(success);
    }
}
