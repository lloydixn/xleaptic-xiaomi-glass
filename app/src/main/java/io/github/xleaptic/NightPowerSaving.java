package io.github.xleaptic;

import android.content.Context;
import android.util.Log;

/**
 * 夜间省电模式：在已开启且处于夜间窗口内时，暂停自动同步并断开手势保活长连；
 * 窗口结束后按用户原有开关恢复。不改动用户开关本身，也不改息屏连接优先级。
 */
final class NightPowerSaving {
    private static final String TAG = "xleaptic.sync";

    private NightPowerSaving() {}

    static boolean active(Context context) {
        return active(new SyncScheduleSettings(context), System.currentTimeMillis());
    }

    static boolean active(SyncScheduleSettings schedule, long nowMs) {
        return schedule.nightPauseEnabled() && schedule.isInNightWindow(nowMs);
    }

    /** 自动同步（后台小时采集 + 前台自动同步）是否允许。手动同步不走此门。 */
    static boolean allowAutoSync(boolean nightEnabled, boolean inWindow) {
        return !(nightEnabled && inWindow);
    }

    static boolean allowAutoSync(SyncScheduleSettings schedule, long nowMs) {
        return allowAutoSync(schedule.nightPauseEnabled(), schedule.isInNightWindow(nowMs));
    }

    /** 手势保活长连是否应挂起（不断开用户开关，仅运行时挂起）。 */
    static boolean suspendKeepAlive(boolean nightEnabled, boolean inWindow) {
        return nightEnabled && inWindow;
    }

    static boolean suspendKeepAlive(SyncScheduleSettings schedule, long nowMs) {
        return suspendKeepAlive(schedule.nightPauseEnabled(), schedule.isInNightWindow(nowMs));
    }

    /**
     * 窗口结束后是否应拉起保活：夜间未挂起，且用户侧保活条件仍成立。
     * 不会把用户关掉的守护/手势重新打开。
     */
    static boolean shouldRestoreKeepAlive(boolean nightEnabled, boolean inWindow,
                                         boolean guardEnabled, boolean hasRing,
                                         boolean paused, boolean gesturesEnabled) {
        if (suspendKeepAlive(nightEnabled, inWindow)) return false;
        return KeepAliveSettings.wanted(guardEnabled, hasRing, paused, gesturesEnabled);
    }

    /**
     * 在边界闹钟、开关切换、开机/进进程时调用：
     * 窗口内挂起保活并断开长连；窗口外按用户配置恢复保活与后台采集任务。
     */
    static void apply(Context context) {
        Context app = context.getApplicationContext();
        SyncScheduleSettings schedule = new SyncScheduleSettings(app);
        boolean on = active(schedule, System.currentTimeMillis());
        RingSession session = RingSession.get(app);
        if (on) {
            session.suspendForNightPowerSaving();
            Log.i(TAG, "night power saving active: auto sync gated, keepalive suspended");
        } else {
            session.resumeAfterNightPowerSaving();
            Log.i(TAG, "night power saving inactive: restore keepalive/sync if user-enabled");
        }
        GestureKeepAliveService.sync(app);
        SyncJobs.reconcile(app, SyncRuntime.get(app).settings);
    }
}
