package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChargeFullNotifierTest {
    @Test public void notifiesOnlyWhenNewlyReachingFullWhileCharging() {
        assertTrue(ChargeFullNotifier.newlyFull(false, 100, true));
        assertFalse(ChargeFullNotifier.newlyFull(true, 100, true));
        assertFalse(ChargeFullNotifier.newlyFull(false, 99, true));
        assertFalse(ChargeFullNotifier.newlyFull(false, 100, false));
    }

    @Test public void fullRequiresChargingAndHundred() {
        assertTrue(ChargeFullNotifier.isFull(100, true));
        assertFalse(ChargeFullNotifier.isFull(100, false));
        assertFalse(ChargeFullNotifier.isFull(80, true));
    }
}
