package io.github.xleaptic.protocol;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BatteryInfoTest {
    @Test public void percentAndChargingFromOpcode3() {
        // BatteryRsp: p3[0]=%, p3[1]==1 charging → frame[1], frame[2]
        byte[] charging = RingProtocol.command(3, 87, 1);
        RingProtocol.Battery bat = RingProtocol.batteryInfo(charging);
        assertEquals(87, bat.percent);
        assertTrue(bat.charging);
        assertEquals(87, RingProtocol.battery(charging));
    }

    @Test public void notChargingWhenSecondByteNotOne() {
        byte[] idle = RingProtocol.command(3, 42, 0);
        RingProtocol.Battery bat = RingProtocol.batteryInfo(idle);
        assertEquals(42, bat.percent);
        assertFalse(bat.charging);
    }
}
