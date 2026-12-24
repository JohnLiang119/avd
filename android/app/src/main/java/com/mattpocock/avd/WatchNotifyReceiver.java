package com.mattpocock.avd;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 手錶通知的接收器（OpenSpec watch-notify D3）：每 15 分鐘問一次電視記憶體；
 * 開機與 App 更新後重新登錄排程（系統在這兩個時機會清掉鬧鐘）。
 */
public class WatchNotifyReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        final Context app = context.getApplicationContext();
        if (WatchNotify.ACTION_POLL_TV.equals(action)) {
            final PendingResult pending = goAsync();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        WatchNotify.pollTv(app);
                    } finally {
                        pending.finish();
                    }
                }
            }, "avd-watch-tv").start();
            return;
        }
        WatchNotify.reschedule(app);
    }
}
