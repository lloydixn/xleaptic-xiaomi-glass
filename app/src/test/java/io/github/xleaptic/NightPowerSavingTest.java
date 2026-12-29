package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NightPowerSavingTest {

    @Test public void autoSyncAllowedOutsideWindowOrWhenDisabled() {
        assertTrue(NightPowerSaving.allowAutoSync(false, true));
        assertTrue(NightPowerSaving.allowAutoSync(false, false));
        assertTrue(NightPowerSaving.allowAutoSync(true, false));
        assertFalse(NightPowerSaving.allowAutoSync(true, true));
    }

    @Test public void keepaliveSuspendedOnlyWhenEnabledAndInWindow() {
        assertFalse(NightPowerSaving.suspendKeepAlive(false, true));
        assertFalse(NightPowerSaving.suspendKeepAlive(true, false));
        assertTrue(NightPowerSaving.suspendKeepAlive(true, true));
    }

    @Test public void restoreRequiresUserEnabledKeepaliveAndOutsideSuspend() {
        // User had keepalive on; window ended -> restore.
        assertTrue(NightPowerSaving.shouldRestoreKeepAlive(
                true, false, true, true, false, true));
        // Still inside window -> do not restore.
        assertFalse(NightPowerSaving.shouldRestoreKeepAlive(
                true, true, true, true, false, true));
        // Mode off, outside window, user on -> restore/run.
        assertTrue(NightPowerSaving.shouldRestoreKeepAlive(
                false, false, true, true, false, true));
        // User turned guard off -> never restore.
        assertFalse(NightPowerSaving.shouldRestoreKeepAlive(
                true, false, false, true, false, true));
        // Gestures off -> never restore.
        assertFalse(NightPowerSaving.shouldRestoreKeepAlive(
                true, false, true, true, false, false));
        // Paused handoff -> never restore.
        assertFalse(NightPowerSaving.shouldRestoreKeepAlive(
                true, false, true, true, true, true));
        // No ring bound -> never restore.
        assertFalse(NightPowerSaving.shouldRestoreKeepAlive(
                true, false, true, false, false, true));
    }

    @Test public void defaultWindowGatingUsesExistingAxisLogic() {
        int start = SyncScheduleSettings.defaultStartAxis(); // 23:00
        int end = SyncScheduleSettings.defaultEndAxis(); // 07:00
        assertTrue(SyncScheduleSettings.inWindowAxis(start, end, 23, 0));
        assertTrue(SyncScheduleSettings.inWindowAxis(start, end, 2, 0));
        assertFalse(SyncScheduleSettings.inWindowAxis(start, end, 7, 0));
        assertFalse(SyncScheduleSettings.inWindowAxis(start, end, 12, 0));
        // Enabled + inside 01:00 -> auto sync blocked.
        assertFalse(NightPowerSaving.allowAutoSync(true,
                SyncScheduleSettings.inWindowAxis(start, end, 1, 0)));
        // Enabled + outside 08:00 -> auto sync allowed.
        assertTrue(NightPowerSaving.allowAutoSync(true,
                SyncScheduleSettings.inWindowAxis(start, end, 8, 0)));
    }
}
