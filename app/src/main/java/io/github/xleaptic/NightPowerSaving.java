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

    /**
     * 我的页紧凑设备条：夜间省电已开启、当前在夜间窗口内，且戒指既未连接也不在搜索/连接中时，
     * 显示「夜间省电中 · 恢复时间」而不是「未连接」。恢复时间是窗口结束时刻，沿用滑轨标签规则
     * （午夜之后加「次日」，默认「次日 07:00」）。只改显示文字，不改连接行为。
     * 返回 null 表示沿用原有状态文字。
     */
    static String myPageNightStatus(boolean nightActive, boolean connected, boolean searching, int endAxis) {
        if (!nightActive || connected || searching) return null;
        return "夜间省电中 · " + SyncScheduleSettings.axisLabel(endAxis) + " 恢复";
    }

    /**
     * 夜间省电状态文字下方的说明。按钮仍是原来的「连接戒指」，行为不变：
     * 夜间省电期间连上后，若不在同步，会再次断开。
     */
    static String myPageNightNote() {
        return "夜间省电期间，应用主动断开了手势保活长连接，并停止自动同步，这不是蓝牙故障。"
                + "双击戒指可以唤醒戒指本身，但应用此时没有保持连接，收不到这次双击，也不会因此重新连接。"
                + "点「连接戒指」仍会尝试连接，但夜间省电期间连上后会再次断开；"
                + "关闭夜间省电模式，或到恢复时间后，会按你原来的开关恢复连接与同步。";
    }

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
