package com.mattpocock.avd;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Date;
import java.util.TimeZone;

/**
 * 錄影輸出檔的建立與收尾（design.md D3），螢幕錄影與網頁錄影共用。
 *
 * API 29+ 寫入 MediaStore 的 Movies/AVD，錄製期間 IS_PENDING=1，完成後設為 0 相簿才看得到；
 * API 24–28 退回 App 專屬的外部 Movies 目錄（不需儲存權限）。
 */
final class RecordOutput {

    static final String LOCATION = "Movies/AVD";
    private static final String TAG = "RecordOutput";

    final String name;
    private final Context context;
    private Uri uri; // API 29+ 的 MediaStore 項目
    private File file; // API 24–28 的檔案
    private ParcelFileDescriptor fd;
    /** 內部音訊模式：MediaRecorder 先寫到暫存檔，結束時與音訊合併進 {@link #fd}。 */
    private File tempVideo;
    private File audioFile;
    private long audioShiftUs;

    private RecordOutput(Context context, String name) {
        this.context = context;
        this.name = name;
    }

    static RecordOutput create(Context context) throws Exception {
        String name = ScreenRecordProfile.fileName(new Date(), TimeZone.getDefault());
        RecordOutput out = new RecordOutput(context, name);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH, LOCATION);
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            out.uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (out.uri == null) throw new IllegalStateException("無法在 " + LOCATION + " 建立檔案");
            out.fd = resolver.openFileDescriptor(out.uri, "rw");
            if (out.fd == null) throw new IllegalStateException("無法寫入 " + LOCATION);
        } else {
            File dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
            if (dir == null) throw new IllegalStateException("沒有可用的儲存空間");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("無法建立資料夾");
            out.file = new File(dir, name);
        }
        return out;
    }

    void applyTo(MediaRecorder recorder) {
        if (fd != null) {
            recorder.setOutputFile(fd.getFileDescriptor());
        } else {
            recorder.setOutputFile(file.getAbsolutePath());
        }
    }

    /** 內部音訊模式：影片先寫到暫存檔（需 API 29+，輸出位置是 MediaStore）。 */
    void applyToTemp(MediaRecorder recorder) throws Exception {
        tempVideo = File.createTempFile("avdvideo", ".mp4", context.getCacheDir());
        recorder.setOutputFile(tempVideo.getAbsolutePath());
    }

    /** 錄影結束後登記內部音訊檔與對時平移（微秒）；audio 為 null 代表沒有音訊（只重新封裝影片）。 */
    void attachAudio(File audio, long shiftUs) {
        audioFile = audio;
        audioShiftUs = shiftUs;
    }

    boolean usesTemp() {
        return tempVideo != null;
    }

    void closeFd() {
        // 暫存模式下，檔案描述元要留到合併完成（finalizeOutput／discard）才關
        if (tempVideo != null) return;
        closeFdNow();
    }

    private void closeFdNow() {
        try {
            if (fd != null) fd.close();
        } catch (Exception e) {
            Log.w(TAG, "關閉輸出檔失敗", e);
        }
        fd = null;
    }

    /** 錄影完成：API 29+ 把 IS_PENDING 設回 0 讓相簿看得到；回傳是否成功。 */
    boolean finalizeOutput() {
        if (tempVideo != null && !muxTemp()) return false;
        if (uri == null) return file != null && file.exists();
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.IS_PENDING, 0);
            context.getContentResolver().update(uri, values, null, null);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "無法完成檔案", e);
            return false;
        }
    }

    /** 錄影失敗或太短：刪掉半成品，不留壞檔。 */
    void discard() {
        cleanupTemp();
        try {
            if (uri != null) context.getContentResolver().delete(uri, null, null);
            if (file != null && file.exists() && !file.delete()) {
                Log.w(TAG, "無法刪除半成品檔案");
            }
        } catch (Exception e) {
            Log.w(TAG, "刪除半成品失敗", e);
        }
    }

    /** 把暫存影片（加上內部音訊）合併寫進最終檔；合併失敗時退回「不含音訊的影片」，至少不丟畫面。 */
    private boolean muxTemp() {
        boolean ok = false;
        try {
            if (fd == null) return false;
            try {
                Mp4Mux.mux(tempVideo, audioFile, fd.getFileDescriptor(), audioShiftUs);
                ok = true;
            } catch (Exception e) {
                Log.e(TAG, "合併影片與內部音訊失敗，改存不含聲音的影片", e);
                ok = copyPlain();
            }
        } finally {
            cleanupTemp();
        }
        return ok;
    }

    private boolean copyPlain() {
        try (FileInputStream in = new FileInputStream(tempVideo);
             FileOutputStream out = new FileOutputStream(fd.getFileDescriptor())) {
            out.getChannel().truncate(0);
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "複製暫存影片失敗", e);
            return false;
        }
    }

    private void cleanupTemp() {
        if (tempVideo != null) {
            if (tempVideo.exists() && !tempVideo.delete()) Log.w(TAG, "無法刪除暫存影片");
            tempVideo = null;
            closeFdNow();
        }
        if (audioFile != null) {
            if (audioFile.exists() && !audioFile.delete()) Log.w(TAG, "無法刪除暫存音訊");
            audioFile = null;
        }
    }

    String uriString() {
        return uri == null ? "" : uri.toString();
    }
}
