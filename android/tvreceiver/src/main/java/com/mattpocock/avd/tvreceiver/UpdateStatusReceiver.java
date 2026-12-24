package com.mattpocock.avd.tvreceiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/**
 * PackageInstaller 的安裝結果（OpenSpec app-auto-update D4）。需要確認時直接開系統安裝畫面
 * （Android 9 允許背景開畫面；接收端有浮窗權限，新版系統亦可），其餘交給 {@link TvUpdater}。
 */
public class UpdateStatusReceiver extends BroadcastReceiver {

    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !TvUpdater.ACTION_STATUS.equals(intent.getAction())) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                } catch (Exception e) {
                    Log.w(ReceiverService.TAG, "自動更新：無法開啟安裝畫面", e);
                }
            }
        }
        TvUpdater updater = TvUpdater.instance;
        if (updater != null) updater.onStatus(intent);
    }
}
