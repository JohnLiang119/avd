package com.mattpocock.avd.tvreceiver;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** 開機（或 App 更新後）啟動接收服務，讓手機隨時連得上（design.md D6）。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            ReceiverService.start(context);
        } catch (Exception e) {
            // 有些電視不允許開機時啟動前景服務；使用者手動開一次 App 即可
            Log.w("AvdTvReceiver", "開機啟動接收服務失敗", e);
        }
    }
}
