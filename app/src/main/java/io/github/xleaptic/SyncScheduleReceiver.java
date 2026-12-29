package io.github.xleaptic;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Night power-saving boundaries, plus boot/time changes so boundary alarms come back
 * after reboot or clock changes (AlarmManager exact alarms are not sticky across reboot).
 */
public final class SyncScheduleReceiver extends BroadcastReceiver {
    static final String ACTION = "io.github.xleaptic.SYNC_SCHEDULE_TICK";

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        SyncScheduleAlarms.scheduleNext(context);
        NightPowerSaving.apply(context);
        Log.i("xleaptic.sync", "schedule receiver applied action=" + action);
    }
}
