package io.github.xleaptic.protocol;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Documents T37 call-push encoding still matches MessPushUtil + Call ANCS bit0. */
public class CallReminderProtocolTest {
    @Test public void callAncsIsOnlyBit0OfFirstByte() {
        byte[] on = ReminderProtocol.setAncs(MessagingAppKind.CALL, true);
        assertTrue(RingProtocol.matches(on, 96));
        assertEquals(0x01, on[1] & 255);
        assertEquals(0x00, on[2] & 255);
    }

    @Test public void callPushTypeIsZero() {
        List<byte[]> frames = ReminderProtocol.pushMsgFrames(ReminderProtocol.TYPE_PHONE_RING, "10000");
        assertEquals(1, frames.size());
        assertEquals(0, frames.get(0)[1] & 255);
        assertEquals(1, frames.get(0)[2] & 255);
        assertEquals(1, frames.get(0)[3] & 255);
    }
}
