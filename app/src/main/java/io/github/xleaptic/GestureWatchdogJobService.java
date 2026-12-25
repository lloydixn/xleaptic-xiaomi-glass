package io.github.xleaptic;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/** 低频看门狗：仅在手势保活本应开启但心跳过期时尝试恢复无障碍与前台服务。 */
public final class GestureWatchdogJobService extends JobService {
    private static final String TAG = "Xleaptic";

    @Override public boolean onStartJob(JobParameters params) {
        Context app = getApplicationContext();
        try {
            if (GestureKeepAliveService.wanted(app)) {
                AccessibilitySelfHeal.restoreIfNeeded(app);
                if (!GestureKeepAliveService.heartbeatFresh(app)) {
                    Intent intent = new Intent(app, GestureKeepAliveService.class)
                            .setAction(GestureKeepAliveService.ACTION_GUARD_RESTART);
                    if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(intent);
                    else app.startService(intent);
                    Log.i(TAG, "watchdog requested gesture keepalive restart");
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "watchdog job failed", e);
        }
        return false;
    }

    @Override public boolean onStopJob(JobParameters params) {
        return false;
    }
}