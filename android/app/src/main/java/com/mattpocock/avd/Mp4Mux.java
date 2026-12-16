package com.mattpocock.avd;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import java.io.File;
import java.io.FileDescriptor;
import java.nio.ByteBuffer;

/**
 * 把影片（MediaRecorder 錄的無聲 MP4）與內部音訊（.m4a）合併成最終 MP4，不重新編碼。
 * 音訊可平移 shiftUs（與影片對時）；平移後時間為負的取樣會被丟掉。audio 為 null 時只是把影片重新封裝。
 */
final class Mp4Mux {

    private Mp4Mux() {}

    private static int selectTrack(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) {
                ex.selectTrack(i);
                return i;
            }
        }
        return -1;
    }

    static void mux(File video, File audio, FileDescriptor out, long shiftUs) throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) throw new IllegalStateException("需要 Android 8 以上");
        MediaExtractor ve = new MediaExtractor();
        MediaExtractor ae = null;
        MediaMuxer muxer = null;
        boolean started = false;
        try {
            ve.setDataSource(video.getAbsolutePath());
            int vi = selectTrack(ve, "video/");
            if (vi < 0) throw new IllegalStateException("影片沒有畫面軌");
            muxer = new MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vt = muxer.addTrack(ve.getTrackFormat(vi));
            int at = -1;
            if (audio != null) {
                ae = new MediaExtractor();
                ae.setDataSource(audio.getAbsolutePath());
                int ai = selectTrack(ae, "audio/");
                if (ai >= 0) {
                    at = muxer.addTrack(ae.getTrackFormat(ai));
                } else {
                    ae.release();
                    ae = null;
                }
            }
            muxer.start();
            started = true;

            ByteBuffer buf = ByteBuffer.allocate(4 * 1024 * 1024);
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean vDone = false;
            boolean aDone = ae == null;
            while (!vDone || !aDone) {
                long vTime = vDone ? Long.MAX_VALUE : ve.getSampleTime();
                if (!vDone && vTime < 0) { vDone = true; continue; }
                long aTime = Long.MAX_VALUE;
                if (!aDone) {
                    long t = ae.getSampleTime();
                    if (t < 0) { aDone = true; continue; }
                    aTime = t + shiftUs;
                    if (aTime < 0) { ae.advance(); continue; } // 比影片還早的音訊：丟掉
                }
                boolean pickVideo = vTime <= aTime;
                MediaExtractor ex = pickVideo ? ve : ae;
                buf.clear();
                int size = ex.readSampleData(buf, 0);
                if (size < 0) {
                    if (pickVideo) vDone = true; else aDone = true;
                    continue;
                }
                int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                bi.set(0, size, pickVideo ? vTime : aTime, flags);
                muxer.writeSampleData(pickVideo ? vt : at, buf, bi);
                ex.advance();
            }
        } finally {
            try { if (muxer != null) { if (started) muxer.stop(); muxer.release(); } } catch (Exception ignored) { /* 已盡力 */ }
            try { ve.release(); } catch (Exception ignored) { /* 已盡力 */ }
            try { if (ae != null) ae.release(); } catch (Exception ignored) { /* 已盡力 */ }
        }
    }
}
