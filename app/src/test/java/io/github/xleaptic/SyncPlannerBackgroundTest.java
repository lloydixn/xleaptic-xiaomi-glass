package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** M1: background capture must share SyncPlanner window rules (no ad-hoc daysToRead). */
public class SyncPlannerBackgroundTest {
    @Test public void backgroundCaptureEnabledFollowsSetting() {
        assertTrue(SyncPlanner.backgroundCaptureEnabled(true));
        assertFalse(SyncPlanner.backgroundCaptureEnabled(false));
    }

    @Test public void planAlwaysIncludesToday() {
        boolean[] has = new boolean[7];
        long[] backfill = new long[7];
        boolean[] plan = SyncPlanner.plan(has, backfill, 1_000_000L);
        assertTrue(plan[0]);
        assertEquals(7, SyncPlanner.serialDays(plan));
    }

    @Test public void freshBackfillSkipsDay() {
        boolean[] has = new boolean[]{false, true, false, false, false, false, false};
        long[] backfill = new long[]{0, 900_000L, 0, 0, 0, 0, 0};
        boolean[] plan = SyncPlanner.plan(has, backfill, 1_000_000L);
        assertTrue(plan[0]);
        assertFalse(plan[1]); // backfilled 100s ago < 6h
    }
}
