package io.github.xleaptic;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

final class SyncScheduleAlarms {
    private static final int REQ = 0x5737;

    static void scheduleNext(Context context) {
        SyncScheduleSettings s = new SyncScheduleSettings(context);
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am == null) return;
        Intent i = new Intent(context, SyncScheduleReceiver.class).setAction(SyncScheduleReceiver.ACTION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getBroadcast(context, REQ, i, flags);
        if (!s.nightPauseEnabled()) {
            am.cancel(pi);
            return;
        }
        long next = nextBoundaryMs(s, System.currentTimeMillis());
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, next, pi);
            }
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
        }
    }

    /** Next occurrence of the custom start or the custom end, whichever comes first. */
    static long nextBoundaryMs(SyncScheduleSettings s, long nowMs) {
        return nextBoundaryForHours(s.nightStartHour(), s.nightEndHour(), nowMs);
    }

    static long nextBoundaryForHours(int startHour, int endHour, long nowMs) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(nowMs);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.set(Calendar.MINUTE, 0);

        Calendar start = (Calendar) c.clone();
        start.set(Calendar.HOUR_OF_DAY, startHour);
        Calendar end = (Calendar) c.clone();
        end.set(Calendar.HOUR_OF_DAY, endHour);

        if (start.getTimeInMillis() <= nowMs) start.add(Calendar.DAY_OF_YEAR, 1);
        if (end.getTimeInMillis() <= nowMs) end.add(Calendar.DAY_OF_YEAR, 1);
        return Math.min(start.getTimeInMillis(), end.getTimeInMillis());
    }
}
