package io.github.xleaptic.protocol;

/**
 * Opcode 60 DeviceSupportReq / DeviceSupportFunctionRsp.
 * Evidence: WorkBuddy 02_ble_protocol_spec §8 — request has no payload; response bits in
 * frame[1..10] (p5[1..10] in vendor Rsp; frame[0]=opcode). p5[8]/frame[8] is never read by vendor.
 */
public final class DeviceSupport {
    public static final int OPCODE = 60;
    /** Number of payload bytes that carry capability bits (frame indices 1..10). */
    public static final int BITMAP_BYTES = 10;

    private DeviceSupport() {}

    public static byte[] request() {
        return RingProtocol.command(OPCODE);
    }

    /**
     * Parses the capability bitmap from a 16-byte command reply.
     * Returns a 10-byte array (copy of frame[1..10]); unknown/short frames throw.
     */
    public static byte[] parseBitmap(byte[] frame) {
        RingProtocol.requireReply(frame, OPCODE);
        byte[] bits = new byte[BITMAP_BYTES];
        System.arraycopy(frame, 1, bits, 0, BITMAP_BYTES);
        return bits;
    }

    public static boolean bit(byte[] bitmap, int byteIndex, int bitIndex) {
        if (bitmap == null || byteIndex < 0 || byteIndex >= bitmap.length) return false;
        if (bitIndex < 0 || bitIndex > 7) return false;
        // Vendor skips a whole byte when it is 0 (all flags false).
        if (bitmap[byteIndex] == 0) return false;
        return (bitmap[byteIndex] & (1 << bitIndex)) != 0;
    }

    // Named flags from 02 §8 / DeviceSupportFunctionRsp.toString — evidence only.
    public static boolean supportTouch(byte[] b) { return bit(b, 0, 0); }
    public static boolean supportGesture(byte[] b) { return bit(b, 0, 7); }
    public static boolean supportRingMusic(byte[] b) { return bit(b, 1, 0); }
    public static boolean supportHeart(byte[] b) { return bit(b, 1, 6); }
    public static boolean supportAlarm(byte[] b) { return bit(b, 5, 6); }
    public static boolean supportDoNotDisturb(byte[] b) { return bit(b, 5, 7); }
    public static boolean supportIntervalBloodOxygen(byte[] b) { return bit(b, 6, 2); }
    public static boolean supportIntervalHeartRate(byte[] b) { return bit(b, 6, 3); }
    public static boolean supportIntervalTemperature(byte[] b) { return bit(b, 6, 7); }
    public static boolean supportEcg(byte[] b) { return bit(b, 8, 1); }
    public static boolean supportEmotion(byte[] b) { return bit(b, 9, 2); }

    public static String toHex(byte[] bitmap) {
        if (bitmap == null) return "";
        StringBuilder sb = new StringBuilder(bitmap.length * 2);
        for (byte value : bitmap) {
            sb.append(String.format("%02x", value & 255));
        }
        return sb.toString();
    }

    public static byte[] fromHex(String hex) {
        if (hex == null || hex.length() != BITMAP_BYTES * 2) return null;
        byte[] out = new byte[BITMAP_BYTES];
        for (int i = 0; i < BITMAP_BYTES; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
