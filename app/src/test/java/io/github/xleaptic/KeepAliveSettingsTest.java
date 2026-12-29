package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class KeepAliveSettingsTest {
    @Test public void guardDefaultsOnAndRespectsStoredOff() {
        assertTrue(KeepAliveSettings.DEFAULT_GUARD_ENABLED);
        assertTrue(KeepAliveSettings.guardEnabled(null));
        assertTrue(KeepAliveSettings.guardEnabled(true));
        assertFalse(KeepAliveSettings.guardEnabled(false));
    }

    @Test public void guardOffGatesWantedAndSessionKeepAlive() {
        assertFalse(KeepAliveSettings.wanted(false, true, false, true));
        assertFalse(KeepAliveSettings.shouldRun(false, true, false));
        assertFalse(KeepAliveSettings.shouldRun(false, false, true));
    }

    @Test public void guardOnKeepsExistingWantedSemantics() {
        assertTrue(KeepAliveSettings.wanted(true, true, false, true));
        assertFalse(KeepAliveSettings.wanted(true, false, false, true));
        assertFalse(KeepAliveSettings.wanted(true, true, true, true));
        assertFalse(KeepAliveSettings.wanted(true, true, false, false));
    }

    @Test public void guardOnRunsWhenSessionOrWantedRequestsKeepAlive() {
        assertTrue(KeepAliveSettings.shouldRun(true, true, false));
        assertTrue(KeepAliveSettings.shouldRun(true, false, true));
        assertFalse(KeepAliveSettings.shouldRun(true, false, false));
    }
}