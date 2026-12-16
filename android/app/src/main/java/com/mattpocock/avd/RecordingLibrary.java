package com.mattpocock.avd;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;

/**
 * 已錄好的影片清單、播放與刪除（OpenSpec android-screen-record D13）。
 *
 * API 29+ 讀寫 MediaStore 的 Movies/AVD（本 App 自己建立的項目不需儲存權限）；
 * API 24–28 讀 App 專屬外部 Movies 目錄。清單只含 AVD 錄的檔，新到舊排序。
 */
final class RecordingLibrary {

    private RecordingLibrary() {}

    /** 清單項目：id 是 content:// 或 FileProvider 的 URI，也是播放／刪除的識別。 */
    static JSONArray list(Context context) throws Exception {
        JSONArray out = new JSONArray();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            String[] cols = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION};
            String sel = MediaStore.Video.Media.RELATIVE_PATH + " LIKE ? AND " + MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?";
            String[] args = {RecordOutput.LOCATION + "/%", "AVD%"};
            try (Cursor c = context.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, sel, args,
                    MediaStore.Video.Media.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext()) {
                    Uri uri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, String.valueOf(c.getLong(0)));
                    JSONObject o = new JSONObject();
                    o.put("id", uri.toString());
                    o.put("name", c.getString(1));
                    o.put("size", c.getLong(2));
                    o.put("addedAt", c.getLong(3) * 1000L);
                    o.put("durationMs", c.getLong(4));
                    out.put(o);
                }
            }
        } else {
            File dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
            File[] files = dir == null ? null : dir.listFiles();
            if (files != null) {
                Arrays.sort(files, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return Long.compare(b.lastModified(), a.lastModified());
                    }
                });
                for (File f : files) {
                    if (!f.getName().endsWith(".mp4")) continue;
                    JSONObject o = new JSONObject();
                    o.put("id", fileUri(context, f).toString());
                    o.put("name", f.getName());
                    o.put("size", f.length());
                    o.put("addedAt", f.lastModified());
                    o.put("durationMs", 0);
                    out.put(o);
                }
            }
        }
        return out;
    }

    private static Uri fileUri(Context context, File f) {
        return FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", f);
    }

    /** 只接受清單裡出現過的項目（本 App 的錄影檔），避免被當成任意檔案的讀取／刪除入口。 */
    private static boolean isListed(Context context, String id) throws Exception {
        JSONArray all = list(context);
        for (int i = 0; i < all.length(); i++) {
            if (id.equals(all.getJSONObject(i).getString("id"))) return true;
        }
        return false;
    }

    static void play(Context context, String id) throws Exception {
        if (id == null || !isListed(context, id)) throw new IllegalArgumentException("找不到這個錄影檔");
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(Uri.parse(id), "video/mp4");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    /** 刪除；回傳是否成功。失敗（例如重裝 App 後檔案已不屬於本 App）由呼叫端提示去相簿刪除。 */
    static boolean delete(Context context, String id) throws Exception {
        if (id == null || !isListed(context, id)) throw new IllegalArgumentException("找不到這個錄影檔");
        Uri uri = Uri.parse(id);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            try {
                return resolver.delete(uri, null, null) > 0;
            } catch (SecurityException e) {
                return false;
            }
        }
        File dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        String name = uri.getLastPathSegment();
        if (dir == null || name == null) return false;
        File f = new File(dir, new File(name).getName());
        return f.exists() && f.delete();
    }
}
