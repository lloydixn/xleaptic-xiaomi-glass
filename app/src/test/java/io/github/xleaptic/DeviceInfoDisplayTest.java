package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DeviceInfoDisplayTest {
    @Test public void emptyVersionShowsDash() {
        assertEquals("--", DeviceInfoStore.versionText(null));
        assertEquals("--", DeviceInfoStore.versionText(""));
        assertEquals("--", DeviceInfoStore.versionText("   "));
        assertEquals("1.2.3", DeviceInfoStore.versionText(" 1.2.3 "));
    }

    @Test public void chargingUnknownIsDashNotNo() {
        assertEquals("--", DeviceInfoStore.chargingText(false, false));
        assertEquals("--", DeviceInfoStore.chargingText(false, true));
        assertEquals("是", DeviceInfoStore.chargingText(true, true));
        assertEquals("否", DeviceInfoStore.chargingText(true, false));
    }
}
