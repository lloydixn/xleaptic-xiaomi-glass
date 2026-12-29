package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * 周期（生理周期）：戒指不采集相关数据，因此按「用户手动录入的本地记录」实现——
 * 只保存本机：上次经期开始日 + 周期长度（默认 28 天）。未录入时为空态（不推测）。
 */
final class CycleTracker {
    private static final String PREFS = "cycle", K_START = "last_start", K_LEN = "length_days";
    static final int DEFAULT_LENGTH = 28;

    private CycleTracker() {}

    static final class Status {
        final LocalDate lastStart, nextStart;
        final int cycleDay, length, daysToNext;

        Status(LocalDate lastStart, int cycleDay, int length, LocalDate nextStart, int daysToNext) {
            this.lastStart = lastStart;
            this.cycleDay = cycleDay;
            this.length = length;
            this.nextStart = nextStart;
            this.daysToNext = daysToNext;
        }

        String phase() {
            if (cycleDay <= 5) return "经期附近";
            if (cycleDay < 14) return "卵泡期";
            if (cycleDay <= 16) return "排卵期附近";
            return "黄体期";
        }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static LocalDate lastStart(Context c) {
        String s = prefs(c).getString(K_START, null);
        if (s == null) return null;
        try { return LocalDate.parse(s); } catch (RuntimeException e) { return null; }
    }

    static int length(Context c) {
        int v = prefs(c).getInt(K_LEN, DEFAULT_LENGTH);
        return v < 18 || v > 45 ? DEFAULT_LENGTH : v;
    }

    static void set(Context c, LocalDate start, int length) {
        prefs(c).edit().putString(K_START, start.toString())
                .putInt(K_LEN, Math.max(18, Math.min(45, length))).apply();
    }

    static void clear(Context c) { prefs(c).edit().remove(K_START).remove(K_LEN).apply(); }

    /** 以某天为参考日的周期状态；未录入返回 null（空态）。 */
    static Status status(Context c, LocalDate day) {
        LocalDate start = lastStart(c);
        if (start == null) return null;
        int len = length(c);
        LocalDate today = day == null ? LocalDate.now() : day;
        if (today.isBefore(start)) return null;
        long since = ChronoUnit.DAYS.between(start, today);
        int cycleDay = (int) (since % len) + 1;
        long cycles = since / len;
        LocalDate next = start.plusDays(cycles * len + len);
        int toNext = (int) ChronoUnit.DAYS.between(today, next);
        return new Status(start, cycleDay, len, next, toNext);
    }
}