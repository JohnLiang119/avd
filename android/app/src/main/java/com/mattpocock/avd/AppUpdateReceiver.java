package com.mattpocock.avd;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 自動更新的接收器（OpenSpec app-auto-update D2）：PackageInstaller 的安裝結果、
 * 新版啟動（MY_PACKAGE_REPLACED，發「已更新」通知）、開機後重新登錄排程。
 */
public class AppUpdateReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (AppUpdate.ACTION_INSTALL_STATUS.equals(action)) {
            AppUpdate.onStatus(context, intent);
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            AppUpdate.onPackageReplaced(context);
        } else {
            AppUpdate.schedule(context);
        }
    }
}
