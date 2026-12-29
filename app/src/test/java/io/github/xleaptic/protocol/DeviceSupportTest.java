package io.github.xleaptic.protocol;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class DeviceSupportTest {
    @Test public void requestIsOpcode60NoPayload() {
        byte[] req = DeviceSupport.request();
        assertEquals(16, req.length);
        assertEquals(60, req[0] & 255);
        for (int i = 1; i < 15; i++) assertEquals(0, req[i]);
        assertTrue(RingProtocol.matches(req, 60));
    }

    @Test public void parseBitmapReadsFrame1to10() {
        int[] payload = new int[14];
        payload[0] = 0b1000_0001; // touch + gesture
        payload[1] = 0b0100_0000; // heart
        payload[5] = 0b1100_0000; // alarm + dnd
        payload[6] = 0b0000_0100; // interval SpO2
        payload[8] = 0b0000_0010; // ecg
        payload[9] = 0b0000_0100; // emotion
        byte[] frame = RingProtocol.command(60, payload);
        byte[] bits = DeviceSupport.parseBitmap(frame);
        assertEquals(10, bits.length);
        assertTrue(DeviceSupport.supportTouch(bits));
        assertTrue(DeviceSupport.supportGesture(bits));
        assertTrue(DeviceSupport.supportHeart(bits));
        assertTrue(DeviceSupport.supportAlarm(bits));
        assertTrue(DeviceSupport.supportDoNotDisturb(bits));
        assertTrue(DeviceSupport.supportIntervalBloodOxygen(bits));
        assertTrue(DeviceSupport.supportEcg(bits));
        assertTrue(DeviceSupport.supportEmotion(bits));
        assertFalse(DeviceSupport.supportRingMusic(bits));
    }

    @Test public void zeroByteMeansAllFlagsFalse() {
        byte[] bits = new byte[10];
        assertFalse(DeviceSupport.supportTouch(bits));
        bits[0] = 1;
        assertTrue(DeviceSupport.supportTouch(bits));
    }

    @Test public void hexRoundTrip() {
        byte[] bits = new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        assertArrayEquals(bits, DeviceSupport.fromHex(DeviceSupport.toHex(bits)));
    }
}
