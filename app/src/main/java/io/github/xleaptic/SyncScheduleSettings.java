package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;

/**
 * Optional pauses for background capture (does not change the 1h / 30min intervals).
 * Night window lives on the noon -> next-noon axis: axis hour 0 = 12:00, 12 = 00:00,
 * 24 = next 12:00. Both ends are editable in whole hours; start stays at least one
 * hour before end on that axis, so the window never wraps past noon.
 * Defaults: start 23:00 (axis 11), end 07:00 (axis 19). Night power-saving mode default off.
 * When enabled and inside the window, auto sync is gated and gesture keepalive is suspended.
 * Charging pause: when enabled, background capture is skipped while the ring is charging.
 */
final class SyncScheduleSettings {
    private static final String PREFS = "sync_schedule";
    private static final String NIGHT_ENABLED = "night_pause_enabled";
    /** T37 key: clock hour of the night start. Still read for migration, still written. */
    private static final String NIGHT_START = "night_start_hour";
    private static final String NIGHT_START_AXIS = "night_start_axis";
    private static final String NIGHT_END_AXIS = "night_end_axis";
    private static final String CHARGING_PAUSE = "pause_when_charging";

    static final int DEFAULT_NIGHT_START_HOUR = 23;
    static final int DEFAULT_NIGHT_END_HOUR = 7;
    /** Kept for callers that referenced the previously fixed end. */
    static final int NIGHT_END_HOUR = DEFAULT_NIGHT_END_HOUR;
    static final int AXIS_HOURS = 24;
    /** Snap and minimum gap between the two thumbs, in axis hours. */
    static final int STEP_HOURS = 1;

    private final SharedPreferences prefs;

    SyncScheduleSettings(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Preference key stays night_pause_enabled; UI label is 夜间省电模式. */
    boolean nightPauseEnabled() { return prefs.getBoolean(NIGHT_ENABLED, false); }
    void setNightPauseEnabled(boolean on) { prefs.edit().putBoolean(NIGHT_ENABLED, on).apply(); }

    /** True when 夜间省电模式 is on and {@code nowMs} is inside the night window. */
    boolean nightPowerSavingActive() {
        return nightPowerSavingActive(System.currentTimeMillis());
    }

    boolean nightPowerSavingActive(long nowMs) {
        return nightPauseEnabled() && isInNightWindow(nowMs);
    }

    /** Clock hour (0-23) -> axis hour. 12 -> 0, 23 -> 11, 0 -> 12, 7 -> 19, 11 -> 23. */
    static int axisOfClockHour(int hour) {
        int h = Math.max(0, Math.min(23, hour));
        return (h - 12 + 24) % 24;
    }

    /** Axis hour (0-24) -> clock hour. 0 and 24 -> 12. */
    static int clockHourOfAxis(int axis) {
        int a = Math.max(0, Math.min(AXIS_HOURS, axis));
        return (a + 12) % 24;
    }

    static int defaultStartAxis() { return axisOfClockHour(DEFAULT_NIGHT_START_HOUR); }
    static int defaultEndAxis() { return axisOfClockHour(DEFAULT_NIGHT_END_HOUR); }

    /**
     * Normalizes a stored pair: clamp to the axis, then keep start <= end - 1.
     * The end wins when they collide, because the end is the newer setting.
     */
    static int[] normalize(int startAxis, int endAxis) {
        int end = Math.max(STEP_HOURS, Math.min(AXIS_HOURS, endAxis));
        int start = Math.max(0, Math.min(AXIS_HOURS - STEP_HOURS, startAxis));
        if (start > end - STEP_HOURS) start = end - STEP_HOURS;
        return new int[] { start, end };
    }

    /** Moves the start thumb; it stops one step before the end. */
    static int clampStartDrag(int wanted, int endAxis) {
        return Math.max(0, Math.min(endAxis - STEP_HOURS, wanted));
    }

    /** Moves the end thumb; it stops one step after the start. */
    static int clampEndDrag(int wanted, int startAxis) {
        return Math.min(AXIS_HOURS, Math.max(startAxis + STEP_HOURS, wanted));
    }

    int nightStartAxis() {
        int start;
        if (prefs.contains(NIGHT_START_AXIS)) {
            start = prefs.getInt(NIGHT_START_AXIS, defaultStartAxis());
        } else {
            int clock = Math.max(0, Math.min(23, prefs.getInt(NIGHT_START, DEFAULT_NIGHT_START_HOUR)));
            start = axisOfClockHour(clock);
        }
        return normalize(start, rawEndAxis())[0];
    }

    int nightEndAxis() {
        return normalize(rawStartAxis(), rawEndAxis())[1];
    }

    private int rawStartAxis() {
        if (prefs.contains(NIGHT_START_AXIS)) return prefs.getInt(NIGHT_START_AXIS, defaultStartAxis());
        int clock = Math.max(0, Math.min(23, prefs.getInt(NIGHT_START, DEFAULT_NIGHT_START_HOUR)));
        return axisOfClockHour(clock);
    }

    private int rawEndAxis() {
        return prefs.getInt(NIGHT_END_AXIS, defaultEndAxis());
    }

    int nightStartHour() { return clockHourOfAxis(nightStartAxis()); }
    int nightEndHour() { return clockHourOfAxis(nightEndAxis()); }

    void setNightStartHour(int hour) { setNightWindowAxis(axisOfClockHour(hour), nightEndAxis()); }

    /** Stores both ends. Values are normalized so start is at least one hour before end. */
    void setNightWindowAxis(int startAxis, int endAxis) {
        int[] n = normalize(startAxis, endAxis);
        prefs.edit()
                .putInt(NIGHT_START_AXIS, n[0])
                .putInt(NIGHT_END_AXIS, n[1])
                .putInt(NIGHT_START, clockHourOfAxis(n[0]))
                .apply();
    }

    boolean pauseWhenCharging() { return prefs.getBoolean(CHARGING_PAUSE, false); }
    void setPauseWhenCharging(boolean on) { prefs.edit().putBoolean(CHARGING_PAUSE, on).apply(); }

    boolean allowBackgroundCaptureNow(boolean ringCharging, boolean chargingKnown) {
        if (nightPauseEnabled() && isInNightWindow(System.currentTimeMillis())) return false;
        if (pauseWhenCharging() && chargingKnown && ringCharging) return false;
        return true;
    }

    boolean isInNightWindow(long nowMs) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(nowMs);
        return inWindowAxis(nightStartAxis(), nightEndAxis(),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    /** Minutes since the most recent 12:00, 0..1439. */
    static int axisMinutes(int hour, int minute) {
        int m = Math.max(0, Math.min(23, hour)) * 60 + Math.max(0, Math.min(59, minute));
        return (m - 12 * 60 + 24 * 60) % (24 * 60);
    }

    /** Paused on [start, end) along the noon -> next-noon axis. */
    static boolean inWindowAxis(int startAxis, int endAxis, int hour, int minute) {
        int[] n = normalize(startAxis, endAxis);
        int now = axisMinutes(hour, minute);
        return now >= n[0] * 60 && now < n[1] * 60;
    }

    /** "23:00", or "次日 07:00" when the axis position is after midnight. Axis 24 -> "次日 12:00". */
    static String axisLabel(int axis) {
        String clock = String.format("%02d:00", clockHourOfAxis(axis));
        return axis >= 12 ? "次日 " + clock : clock;
    }

    String nightWindowLabel() {
        return axisLabel(nightStartAxis()) + "–" + axisLabel(nightEndAxis());
    }
}
