package io.github.xleaptic.protocol;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Call / message reminder frames from decompiled MessPushUtil + SetANCSReq + stop vibration.
 * ANCS writes follow the original app: {@code new SetANCSReq()} (zero base) then one bit setter.
 */
public final class ReminderProtocol {
    private ReminderProtocol() {}

    public static final int OPCODE_PUSH_MSG = 114;       // 0x72
    public static final int OPCODE_SET_ANCS = 96;        // 0x60
    public static final int OPCODE_GET_ANCS = 97;        // 0x61
    public static final int OPCODE_NOTIFY_EVENT = 81;    // 0x51

    public static final byte TYPE_PHONE_RING = 0;
    public static final byte TYPE_SMS = 1;
    public static final byte TYPE_QQ = 2;
    public static final byte TYPE_WECHAT = 3;
    public static final byte TYPE_PHONE_ACTION = 4;
    public static final byte TYPE_FACEBOOK = 5;
    public static final byte TYPE_WHATSAPP = 6;
    public static final byte TYPE_TWITTER = 7;
    public static final byte TYPE_SKYPE = 8;
    public static final byte TYPE_LINE = 9;

    public static final int MAX_CHARS = 128;
    public static final int CHUNK = 11;

    /**
     * UTF-8 chunked PushMsgUintReq frames (opcode 114).
     * index starts at 1; non-last chunks are 11 bytes; last chunk padded to 11 with zeros;
     * text longer than 128 chars is truncated (same as MessPushUtil).
     */
    public static List<byte[]> pushMsgFrames(int type, String text) {
        List<byte[]> frames = new ArrayList<>();
        if (text == null || text.isEmpty()) return frames;
        if (text.length() > MAX_CHARS) text = text.substring(0, MAX_CHARS);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        int total = bytes.length / CHUNK;
        if (total == 0) total = 1;
        else if (bytes.length % CHUNK > 0) total++;
        for (int i = 0; i < total; i++) {
            int index = i + 1;
            byte[] chunk = new byte[CHUNK];
            int offset = i * CHUNK;
            int copy = Math.min(CHUNK, bytes.length - offset);
            if (copy > 0) System.arraycopy(bytes, offset, chunk, 0, copy);
            int[] payload = new int[3 + CHUNK];
            payload[0] = type & 0xff;
            payload[1] = total & 0xff;
            payload[2] = index & 0xff;
            for (int c = 0; c < CHUNK; c++) payload[3 + c] = chunk[c] & 0xff;
            frames.add(RingProtocol.command(OPCODE_PUSH_MSG, payload));
        }
        return frames;
    }

    /**
     * Original {@code RingBleMessagingAppKind.buildAncsReq}: {@code new SetANCSReq()} then one setter.
     * Payload is two bytes [b, c]; only the mapped bit for {@code kind} is set when enabled.
     */
    public static byte[] setAncs(MessagingAppKind kind, boolean enabled) {
        int b = 0;
        int c = 0;
        if (enabled) {
            if (kind.ancsByteIndex == 0) b = 1 << kind.ancsBit;
            else c = 1 << kind.ancsBit;
        }
        return RingProtocol.command(OPCODE_SET_ANCS, b, c);
    }

    /** GET ANCS 0x61 — request only; reply parsing not required for push path. */
    public static byte[] getAncs() {
        return RingProtocol.command(OPCODE_GET_ANCS);
    }

    /**
     * Hangup stop vibration: NotificationEventNotifyReq custom vibration
     * event=9, priority=0, mode=1, loop=1, active=1, pause=0 → payload 09 00 01 01 01 00.
     * Evidence: RingBleVibrationBridge.u() → o(0,1,1,1,0) → getCustomVibrationInstance.
     */
    public static byte[] stopCallVibration() {
        return RingProtocol.command(OPCODE_NOTIFY_EVENT, 0x09, 0x00, 0x01, 0x01, 0x01, 0x00);
    }

    /** Display text for call push: empty / blank number becomes "10000" (original). */
    public static String callDisplayText(String phoneNumber) {
        if (phoneNumber == null || phoneNumber.trim().isEmpty()) return "10000";
        return phoneNumber.trim();
    }

    /** Compose title + text for message push (title before text when both present). */
    public static String messageDisplayText(String title, String text) {
        String t = title == null ? "" : title.trim();
        String b = text == null ? "" : text.trim();
        if (t.isEmpty()) return b;
        if (b.isEmpty()) return t;
        if (b.startsWith(t)) return b;
        return t + " " + b;
    }
}
