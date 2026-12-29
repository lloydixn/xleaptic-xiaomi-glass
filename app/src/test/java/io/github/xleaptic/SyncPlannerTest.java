package io.github.xleaptic;

import org.junit.Test;

import java.time.LocalDate;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncPlannerTest {
    private static final long MIN = 60_000L;
    private static final long HOUR = 60 * MIN;

    @Test public void foregroundAutoSyncRunsOnceAndSuccessSuppressesRetriggers() {
        SyncPlanner.ForegroundGate gate = new SyncPlanner.ForegroundGate();
        gate.enterForeground();
        // Health page onShown / MainActivity.onResume before READY: no attempt consumed.
        assertFalse(gate.tryAuto(false));
        assertFalse(gate.autoAttempted());
        // First READY while foreground starts the one automatic attempt.
        assertTrue(gate.tryAuto(true));
        // Successful attempt finishes; tab switch / returning to health page / READY reconnect
        // all call tryAuto again in the same foreground stay and must be suppressed.
        assertFalse(gate.tryAuto(true));
        assertFalse(gate.tryAuto(true));
        assertFalse(gate.tryAuto(true));
        assertTrue(gate.autoAttempted());
        // A second started activity (sub-page) does not reset the stay either.
        gate.updateVisibility(true, false);
        assertFalse(gate.tryAuto(true));
    }

    @Test public void failedForegroundAutoSyncDoesNotRetryLoopButNextOpenCanTryAgain() {
        SyncPlanner.ForegroundGate gate = new SyncPlanner.ForegroundGate();
        gate.enterForeground();
        assertTrue(gate.tryAuto(true)); // first attempt, later fails
        // Failure must not auto-retry while app stays foreground (tab switches/READY reconnect).
        assertFalse(gate.tryAuto(true));
        assertFalse(gate.tryAuto(true));
        // Leaving and reopening the app starts a new foreground stay and may try once again
        // immediately (no shared 10-minute interval gate blocks the next open).
        gate.leaveForeground();
        gate.enterForeground();
        assertTrue(gate.tryAuto(true));
        assertFalse(gate.tryAuto(true));
    }

    @Test public void backgroundReadyDoesNotTriggerAutoSyncAndKeepsNextForegroundAttempt() {
        SyncPlanner.ForegroundGate gate = new SyncPlanner.ForegroundGate();
        // Background READY (gesture keepalive/service reconnect) with app backgrounded.
        gate.leaveForeground();
        assertFalse(gate.tryAuto(true));
        assertFalse(gate.autoAttempted());
        // Opening the app later still gets its one foreground auto attempt.
        gate.enterForeground();
        assertTrue(gate.tryAuto(true));
    }

    @Test public void hiddenRecentsCardFollowsSameBackgroundAndForegroundRule() {
        SyncPlanner.ForegroundGate gate = new SyncPlanner.ForegroundGate();
        // Hidden-recents-card is on, but app is backgrounded (activity stopped): no auto sync.
        gate.updateVisibility(false, true);
        assertFalse(gate.foreground());
        assertFalse(gate.tryAuto(true));
        // Hidden card does not block the foreground auto sync while the app is actually open.
        gate.updateVisibility(true, true);
        assertTrue(gate.foreground());
        assertTrue(gate.tryAuto(true));
        assertFalse(gate.tryAuto(true));
        // Going background again with hidden card on blocks READY just like the normal card.
        gate.updateVisibility(false, true);
        assertFalse(gate.tryAuto(true));
        gate.updateVisibility(false, false);
        assertFalse(gate.tryAuto(true));
    }

    @Test public void foregroundAutoWaitsForReadyWithoutConsumingAttempt() {
        SyncPlanner.ForegroundGate gate = new SyncPlanner.ForegroundGate();
        gate.enterForeground();
        assertFalse(gate.tryAuto(false));
        assertFalse(gate.tryAuto(false));
        assertFalse(gate.autoAttempted());
        assertTrue(gate.tryAuto(true));
        assertFalse(gate.tryAuto(true));
    }

    @Test public void manualSyncInForegroundSuppressesRedundantAutoButStaysUnrestricted() {
        SyncPlanner.ForegroundGate gate = new SyncPlanner.ForegroundGate();
        gate.enterForeground();
        gate.noteExplicitSync();
        assertFalse(gate.tryAuto(true)); // manual sync already handled this foreground stay
        gate.leaveForeground();
        gate.enterForeground();
        assertTrue(gate.tryAuto(true)); // next open is fresh
    }

    @Test public void backgroundCaptureSwitchAndOneHourPeriodAreUnchanged() {
        assertTrue(SyncPlanner.backgroundCaptureEnabled(true));
        assertFalse(SyncPlanner.backgroundCaptureEnabled(false));
        assertEquals(TimeUnit.HOURS.toMillis(1), SyncPlanner.BACKGROUND_CAPTURE_PERIOD_MS);
    }

    @Test public void foregroundAutoSyncAtMostOnceWithinThirtyMinutes() {
        long now = 1_800_000_000_000L;
        long min = 60_000L;
        assertTrue(SyncPlanner.foregroundAutoDue(0, now));
        assertFalse(SyncPlanner.foregroundAutoDue(now, now));
        assertFalse(SyncPlanner.foregroundAutoDue(now - 29 * min, now));
        assertTrue(SyncPlanner.foregroundAutoDue(now - 30 * min, now));
        assertFalse(SyncPlanner.foregroundAutoDue(now + min, now));
        assertEquals(30 * min, SyncPlanner.FOREGROUND_AUTO_MIN_INTERVAL_MS);
    }
    @Test public void planAlwaysSyncsTodayAndFillsMissingOrStaleDays() {
        long now = 100 * HOUR;
        boolean[] has = new boolean[SyncPlanner.WINDOW_DAYS];
        long[] backfill = new long[SyncPlanner.WINDOW_DAYS];
        // day 1: has samples, backfilled an hour ago -> fresh, skip
        has[1] = true;
        backfill[1] = now - HOUR;
        // day 2: has samples, backfilled seven hours ago -> stale, include
        has[2] = true;
        backfill[2] = now - 7 * HOUR;
        // day 3: has samples but never backfilled -> include
        has[3] = true;
        // day 4: no samples even though backfilled recently -> gap, include
        has[4] = false;
        backfill[4] = now - HOUR;
        // day 5: has samples, backfilled >6h ago -> stale, include
        has[5] = true;
        backfill[5] = now - 6 * HOUR - 1;
        // day 6: has samples and backfilled 5h ago -> skip
        has[6] = true;
        backfill[6] = now - 5 * HOUR;

        boolean[] plan = SyncPlanner.plan(has, backfill, now);
        assertEquals(SyncPlanner.WINDOW_DAYS, plan.length);
        assertArrayEquals(new boolean[]{true, false, true, true, true, true, false}, plan);
        assertFalse(SyncPlanner.allPlanned(plan));
        assertEquals(6, SyncPlanner.serialDays(plan));
    }

    @Test public void planWithNoSamplesCoversWholeWindow() {
        boolean[] plan = SyncPlanner.plan(new boolean[SyncPlanner.WINDOW_DAYS],
                new long[SyncPlanner.WINDOW_DAYS], 10_000_000L);
        assertArrayEquals(SyncPlanner.fullWindow(), plan);
        assertTrue(SyncPlanner.allPlanned(plan));
        assertEquals(SyncPlanner.WINDOW_DAYS, SyncPlanner.serialDays(plan));
    }

    @Test public void planNullInputsStillSyncToday() {
        boolean[] plan = SyncPlanner.plan(null, null, 10_000_000L);
        assertTrue(plan[0]);
        for (int i = 1; i < plan.length; i++) assertTrue(plan[i]);
    }

    @Test public void fullWindowAndAllPlannedMatch() {
        assertTrue(SyncPlanner.allPlanned(SyncPlanner.fullWindow()));
        boolean[] onlyToday = new boolean[SyncPlanner.WINDOW_DAYS];
        onlyToday[0] = true;
        assertFalse(SyncPlanner.allPlanned(onlyToday));
        assertEquals(1, SyncPlanner.serialDays(onlyToday));
        assertFalse(SyncPlanner.allPlanned(null));
    }

    @Test public void coversUsesDayOffsets() {
        LocalDate today = LocalDate.of(2026, 12, 27);
        boolean[] plan = {true, false, true, false, false, false, false};
        assertTrue(SyncPlanner.covers(plan, today, today));
        assertFalse(SyncPlanner.covers(plan, today.minusDays(1), today));
        assertTrue(SyncPlanner.covers(plan, today.minusDays(2), today));
        assertFalse(SyncPlanner.covers(plan, today.plusDays(1), today));
        assertFalse(SyncPlanner.covers(plan, today.minusDays(7), today));
        assertFalse(SyncPlanner.covers(null, today, today));
    }

    @Test public void flightRunsOneSyncWithOnePendingRerun() {
        SyncPlanner.Flight flight = new SyncPlanner.Flight();
        assertTrue(flight.request());
        assertTrue(flight.running());
        assertFalse(flight.pending());

        // Second and third requests while running only merge into one pending rerun.
        assertFalse(flight.request());
        assertFalse(flight.request());
        assertTrue(flight.pending());

        assertTrue(flight.complete());
        assertTrue(flight.running());
        assertFalse(flight.pending());

        assertFalse(flight.complete());
        assertFalse(flight.running());
    }

    @Test public void flightAbortReportsQueuedPendingAndClearsBoth() {
        SyncPlanner.Flight flight = new SyncPlanner.Flight();
        assertTrue(flight.request());
        assertFalse(flight.request());
        assertTrue(flight.abort());
        assertFalse(flight.running());
        assertFalse(flight.pending());

        assertTrue(flight.request());
        assertFalse(flight.abort());
        assertFalse(flight.running());

        flight.request();
        flight.request();
        flight.reset();
        assertFalse(flight.running());
        assertFalse(flight.pending());
    }
}