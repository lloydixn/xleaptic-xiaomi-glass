package io.github.xleaptic.protocol;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ReminderProtocolTest {

    @Test public void pushMsgSingleChunkPadsToEleven() {
        List<byte[]> frames = ReminderProtocol.pushMsgFrames(ReminderProtocol.TYPE_PHONE_RING, "hi");
        assertEquals(1, frames.size());
        byte[] f = frames.get(0);
        assertTrue(RingProtocol.matches(f, 114));
        assertEquals(0, f[1] & 255); // type
        assertEquals(1, f[2] & 255); // total
        assertEquals(1, f[3] & 255); // index
        assertEquals('h', f[4] & 255);
        assertEquals('i', f[5] & 255);
        for (int i = 6; i <= 14; i++) assertEquals(0, f[i]);
    }

    @Test public void pushMsgSplitsUtf8AtElevenBytes() {
        // 12 ASCII bytes → 2 packets
        String text = "abcdefghijkl";
        List<byte[]> frames = ReminderProtocol.pushMsgFrames(ReminderProtocol.TYPE_SMS, text);
        assertEquals(2, frames.size());
        assertEquals(2, frames.get(0)[2] & 255); // total
        assertEquals(1, frames.get(0)[3] & 255); // index
        assertEquals(2, frames.get(1)[3] & 255);
        assertEquals('a', frames.get(0)[4] & 255);
        assertEquals('k', frames.get(0)[14] & 255); // last of first 11-byte chunk
        assertEquals('l', frames.get(1)[4] & 255); // second chunk starts at byte 11
        assertEquals(0, frames.get(1)[5]);
    }

    @Test public void pushMsgTruncatesOver128Chars() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 140; i++) sb.append('a');
        List<byte[]> frames = ReminderProtocol.pushMsgFrames(3, sb.toString());
        int totalBytes = 0;
        for (byte[] f : frames) {
            // count non-header payload that may include padding zeros on last — use UTF-8 of truncated
        }
        byte[] expected = sb.substring(0, 128).getBytes(StandardCharsets.UTF_8);
        int chunks = expected.length / 11;
        if (chunks == 0) chunks = 1;
        else if (expected.length % 11 > 0) chunks++;
        assertEquals(chunks, frames.size());
    }

    @Test public void setAncsCallSetsOnlyBit0OfFirstByte() {
        byte[] on = ReminderProtocol.setAncs(MessagingAppKind.CALL, true);
        assertTrue(RingProtocol.matches(on, 96));
        assertEquals(0x01, on[1] & 255);
        assertEquals(0x00, on[2] & 255);
        byte[] off = ReminderProtocol.setAncs(MessagingAppKind.CALL, false);
        assertEquals(0x00, off[1] & 255);
        assertEquals(0x00, off[2] & 255);
    }

    @Test public void setAncsWechatAndLineBitsMatchOriginalSetters() {
        // Wechat → s() → b bit 3; Line → i() → c bit 0
        byte[] wechat = ReminderProtocol.setAncs(MessagingAppKind.WECHAT, true);
        assertEquals(1 << 3, wechat[1] & 255);
        assertEquals(0, wechat[2] & 255);
        byte[] line = ReminderProtocol.setAncs(MessagingAppKind.LINE, true);
        assertEquals(0, line[1] & 255);
        assertEquals(1 << 0, line[2] & 255);
    }

    @Test public void setAncsOtherUsesHighBitOfSecondByte() {
        byte[] other = ReminderProtocol.setAncs(MessagingAppKind.OTHER, true);
        assertEquals(0, other[1] & 255);
        assertEquals(1 << 7, other[2] & 255);
    }

    @Test public void stopCallVibrationPayloadMatchesEvidence() {
        byte[] frame = ReminderProtocol.stopCallVibration();
        assertTrue(RingProtocol.matches(frame, 81));
        assertArrayEquals(new byte[]{0x09, 0x00, 0x01, 0x01, 0x01, 0x00},
                new byte[]{frame[1], frame[2], frame[3], frame[4], frame[5], frame[6]});
    }

    @Test public void callDisplayTextUses10000WhenEmpty() {
        assertEquals("10000", ReminderProtocol.callDisplayText(null));
        assertEquals("10000", ReminderProtocol.callDisplayText("  "));
        assertEquals("13800138000", ReminderProtocol.callDisplayText("13800138000"));
    }

    @Test public void getAncsOpcode61() {
        assertTrue(RingProtocol.matches(ReminderProtocol.getAncs(), 97));
    }

    @Test public void messagingKindPackageMap() {
        assertEquals(MessagingAppKind.WECHAT, MessagingAppKind.forPackage("com.tencent.mm"));
        assertEquals(MessagingAppKind.SMS, MessagingAppKind.forPackage("com.google.android.apps.messaging"));
        assertEquals(MessagingAppKind.OTHER, MessagingAppKind.forPackage("com.example.unknown"));
    }
}
