package com.mattpocock.avd;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * 每 15 分鐘（不計量網路）的自動更新檢查（OpenSpec app-auto-update D2）。
 * 下載可能要數十秒，放在背景執行緒；系統中止時停下下載，下次再試。
 */
public class AppUpdateJobService extends JobService {

    private volatile boolean stopped;

    @Override
    public boolean onStartJob(final JobParameters params) {
        stopped = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AppUpdate.runCheck(AppUpdateJobService.this, () -> stopped);
                } finally {
                    jobFinished(params, false);
                }
            }
        }, "avd-app-update").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return false; // 週期工作，下一個週期會再跑
    }
}
