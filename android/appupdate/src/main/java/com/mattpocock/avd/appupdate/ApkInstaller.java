package com.mattpocock.avd.appupdate;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 以 PackageInstaller 安裝 APK（OpenSpec app-auto-update D1）。
 *
 * Android 12 起，持有 REQUEST_INSTALL_PACKAGES 與 UPDATE_PACKAGES_WITHOUT_USER_ACTION 的 App
 * 「更新自己」時可設 USER_ACTION_NOT_REQUIRED，不跳確認畫面；系統仍要求確認時，結果會是
 * STATUS_PENDING_USER_ACTION，由呼叫端決定開確認畫面或發通知。
 */
public final class ApkInstaller {

    private ApkInstaller() {
    }

    /** 讀 APK 的套件資訊；不是有效 APK 回 null。 */
    @SuppressWarnings("deprecation")
    public static PackageInfo archiveInfo(Context context, File apk) {
        try {
            return context.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        } catch (Exception e) {
            return null;
        }
    }

    /** 已安裝版本的 versionName；沒安裝回 null。 */
    public static String installedVersion(Context context, String packageName) {
        PackageInfo info = installedInfo(context, packageName);
        return info == null ? null : info.versionName;
    }

    @SuppressWarnings("deprecation")
    public static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static PackageInfo installedInfo(Context context, String packageName) {
        try {
            return context.getPackageManager().getPackageInfo(packageName, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /**
     * 確認下載的 APK 是指定套件、且 versionCode 比已安裝的新（沒安裝也算通過）。
     * 回傳 null 表示通過，否則為原因。
     */
    public static String verify(Context context, File apk, String packageName) {
        PackageInfo archive = archiveInfo(context, apk);
        if (archive == null) return "不是有效的 APK";
        if (!packageName.equals(archive.packageName)) return "套件名稱不符：" + archive.packageName;
        PackageInfo installed = installedInfo(context, packageName);
        if (installed != null && versionCode(archive) <= versionCode(installed)) {
            return "版本沒有比較新（" + versionCode(archive) + " ≤ " + versionCode(installed) + "）";
        }
        return null;
    }

    /** 結果 PendingIntent：Android 12 起必須 MUTABLE，系統才能放入安裝結果。 */
    public static PendingIntent statusIntent(Context context, Intent intent, int requestCode) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
        return PendingIntent.getBroadcast(context, requestCode, intent, flags);
    }

    /**
     * 建立工作階段、寫入 APK 並提交；結果送到 status。
     *
     * @param noUserAction Android 12 以上設 USER_ACTION_NOT_REQUIRED（只對「更新自己」或安裝來源為自己的 App 有效）
     */
    public static int commit(Context context, File apk, String packageName, boolean noUserAction,
                             PendingIntent status) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(packageName);
        params.setSize(apk.length());
        if (noUserAction && Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int sessionId = installer.createSession(params);
        PackageInstaller.Session session = installer.openSession(sessionId);
        try {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                session.fsync(out);
            }
            session.commit(status.getIntentSender());
            return sessionId;
        } catch (IOException | RuntimeException e) {
            try {
                session.abandon();
            } catch (RuntimeException ignored) {
                // 已結束的工作階段不能再放棄，沒有後續可做
            }
            throw e;
        } finally {
            try {
                session.close();
            } catch (RuntimeException ignored) {
                // 放棄後再關閉可能丟例外
            }
        }
    }
}
