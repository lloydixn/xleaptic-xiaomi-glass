package io.github.xleaptic;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

/** 单进程保活：用 JobScheduler 低频率巡检替代常驻的第二进程。 */
final class GestureWatchdog {
    private static final String TAG = "Xleaptic";
    static final int JOB_ID = 512;
    private static final long PERIOD_MS = 15L * 60L * 1000L;

    private GestureWatchdog() {}

    static void schedule(Context context) {
        Context app = context.getApplicationContext();
        try {
            JobScheduler scheduler = app.getSystemService(JobScheduler.class);
            if (scheduler == null) return;
            if (scheduler.getPendingJob(JOB_ID) != null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(app, GestureWatchdogJobService.class))
                    .setPeriodic(PERIOD_MS)
                    .setPersisted(true)
                    .build();
            scheduler.schedule(job);
            Log.i(TAG, "gesture watchdog scheduled");
        } catch (RuntimeException e) {
            Log.w(TAG, "gesture watchdog schedule failed", e);
        }
    }

    static void cancel(Context context) {
        try {
            JobScheduler scheduler = context.getApplicationContext().getSystemService(JobScheduler.class);
            if (scheduler != null) scheduler.cancel(JOB_ID);
        } catch (RuntimeException e) {
            Log.w(TAG, "gesture watchdog cancel failed", e);
        }
    }
}