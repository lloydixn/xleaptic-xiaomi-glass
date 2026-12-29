package io.github.xleaptic;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;

/**
 * Pure scheduling rules for the foreground health sync and background capture schedule.
 * Kept free of Android dependencies so every rule stays unit-testable.
 */
final class SyncPlanner {
    /** Sync window: today plus the previous six days. */
    static final int WINDOW_DAYS = 7;
    /** A day that already has samples is only backfilled again after six hours. */
    static final long BACKFILL_FRESH_MS = 6 * 60 * 60_000L;
    /** Background capture keeps JobScheduler's one-hour periodic cadence. */
    static final long BACKGROUND_CAPTURE_PERIOD_MS = 60 * 60_000L;

    private SyncPlanner() {}

    /** Background capture is controlled only by the background-sync setting; off cancels the job. */
    static boolean backgroundCaptureEnabled(boolean collectsEnabled) {
        return collectsEnabled;
    }

    /** taylor 定版 13:52：前台自动同步在 30 分钟内最多一次。 */
    static final long FOREGROUND_AUTO_MIN_INTERVAL_MS = 30 * 60_000L;

    /**
     * 前台自动同步是否允许：距最近一次成功保存或最近一次前台自动尝试已满 30 分钟，或尚无记录。
     * 时钟回拨（now 早于记录）视为未到期，避免立刻再同步。
     */
    static boolean foregroundAutoDue(long lastMs, long nowMs) {
        return lastMs <= 0 || (nowMs >= lastMs && nowMs - lastMs >= FOREGROUND_AUTO_MIN_INTERVAL_MS);
    }


    /**
     * The hidden-recents-card toggle only hides the task entry. It never turns a backgrounded
     * app into a foreground one, so visibility rules are identical whether the card is hidden or not.
     */
    static boolean foregroundVisible(boolean activityVisible, boolean recentsHidden) {
        return activityVisible;
    }

    /**
     * Foreground auto-sync gate: at most one auto attempt per foreground stay.
     *
     * Entering foreground (first activity started after background) starts a fresh stay and clears
     * the attempt. A started attempt (success or failure) suppresses further auto triggers while
     * the app stays foreground: tab switches, returning to health page and READY reconnects do not
     * re-trigger. Leaving foreground (last activity stopped, including with hidden-recents-card on)
     * blocks READY auto triggers; the next foreground entry may attempt again. Manual syncs are
     * never blocked by this gate.
     */
    static final class ForegroundGate {
        private boolean foreground;
        private boolean autoAttempted;

        boolean foreground() { return foreground; }
        boolean autoAttempted() { return autoAttempted; }

        void enterForeground() {
            foreground = true;
            autoAttempted = false;
        }

        void leaveForeground() {
            foreground = false;
        }

        /** Applies lifecycle visibility: background stays background even when recents are hidden. */
        void updateVisibility(boolean activityVisible, boolean recentsHidden) {
            boolean visible = foregroundVisible(activityVisible, recentsHidden);
            if (visible) {
                if (!foreground) enterForeground();
            } else if (foreground) {
                leaveForeground();
            }
        }

        /**
         * Consumes the single auto attempt of the current foreground stay when the ring is ready.
         * Returns true only for the caller that should start the automatic sync.
         */
        boolean tryAuto(boolean ready) {
            if (!foreground || autoAttempted || !ready) return false;
            autoAttempted = true;
            return true;
        }

        /** A foreground manual/backfill sync also suppresses redundant auto sync this stay. */
        void noteExplicitSync() {
            if (foreground) autoAttempted = true;
        }
    }

    /**
     * Builds the plan for one sync run. Index 0 is today and is always planned; offsets 1..6 are
     * planned only when that day has no samples yet or its last backfill is older than six hours.
     */
    static boolean[] plan(boolean[] hasSamples, long[] lastBackfillMs, long nowMs) {
        boolean[] result = new boolean[WINDOW_DAYS];
        result[0] = true;
        for (int offset = 1; offset < WINDOW_DAYS; offset++) {
            boolean has = hasSamples != null && offset < hasSamples.length && hasSamples[offset];
            long backfilledAt = lastBackfillMs != null && offset < lastBackfillMs.length ? lastBackfillMs[offset] : 0L;
            result[offset] = !has || backfilledAt <= 0 || nowMs - backfilledAt > BACKFILL_FRESH_MS;
        }
        return result;
    }

    static boolean[] fullWindow() {
        boolean[] all = new boolean[WINDOW_DAYS];
        Arrays.fill(all, true);
        return all;
    }

    static boolean allPlanned(boolean[] plan) {
        if (plan == null || plan.length < WINDOW_DAYS) return false;
        for (int i = 0; i < WINDOW_DAYS; i++) if (!plan[i]) return false;
        return true;
    }

    /** Days the serial channel must request so every planned day is covered (highest offset + 1). */
    static int serialDays(boolean[] plan) {
        for (int offset = plan.length - 1; offset >= 0; offset--) if (plan[offset]) return offset + 1;
        return 1;
    }

    static boolean covers(boolean[] plan, LocalDate day, LocalDate today) {
        if (plan == null || day == null || today == null) return false;
        long offset = ChronoUnit.DAYS.between(day, today);
        return offset >= 0 && offset < plan.length && plan[(int) offset];
    }

    /** Single-flight trigger queue: at most one running sync and one merged pending request. */
    static final class Flight {
        private boolean running;
        private boolean pending;

        /** Returns true when the caller should start the sync now; otherwise marks one pending rerun. */
        boolean request() {
            if (running) { pending = true; return false; }
            running = true;
            return true;
        }

        boolean running() { return running; }
        boolean pending() { return pending; }

        /** Marks the current run finished; returns true when a pending request should start next. */
        boolean complete() {
            if (pending) { pending = false; return true; }
            running = false;
            return false;
        }

        /** Aborts the current run and returns whether a pending request had been queued. */
        boolean abort() {
            running = false;
            boolean queued = pending;
            pending = false;
            return queued;
        }

        void reset() { running = false; pending = false; }
    }
}