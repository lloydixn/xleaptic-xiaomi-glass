package io.github.xleaptic.protocol;

import java.time.LocalDate;
import java.time.ZonedDateTime;

public final class RingProtocol {
    private RingProtocol() {}

    public static byte[] command(int opcode, int... payload) {
        if (payload.length > 14) throw new IllegalArgumentException("Payload exceeds 14 bytes");
        byte[] frame = new byte[16];
        frame[0] = (byte) opcode;
        for (int i = 0; i < payload.length; i++) frame[i + 1] = (byte) payload[i];
        frame[15] = checksum(frame);
        return frame;
    }

    private static byte checksum(byte[] frame) {
        int sum = 0;
        for (int i = 0; i < 15; i++) sum += frame[i];
        return (byte) sum;
    }

    public static boolean matches(byte[] frame, int opcode) {
        return frame.length == 16 && (frame[0] & 0x7f) == opcode && frame[15] == checksum(frame);
    }

    /** Call after matches(). Negative means a normal reply. */
    public static int errorCode(byte[] frame) {
        return frame[0] < 0 ? frame[1] & 255 : -1;
    }

    public static byte[] clock(ZonedDateTime now) {
        return command(1, bcd(now.getYear() % 100), bcd(now.getMonthValue()), bcd(now.getDayOfMonth()),
                bcd(now.getHour()), bcd(now.getMinute()), bcd(now.getSecond()), 0);
    }

    static byte bcd(int value) {
        return (byte) ((value / 10 << 4) | (value % 10));
    }

    public static byte[] historyRequest(int opcode, LocalDate today, int dayOffset) {
        switch (opcode) {
            case 21:
                // The ring encodes its local wall clock as if the time zone were UTC.
                long seconds = today.minusDays(dayOffset).toEpochDay() * 86_400L;
                return command(opcode, (int) seconds, (int) (seconds >> 8),
                        (int) (seconds >> 16), (int) (seconds >> 24));
            case 55:
            case 57:
                return command(opcode, dayOffset & 0xff);
            case 67:
                return command(opcode, dayOffset, 15, 0, 95, 1);
            default:
                throw new IllegalArgumentException("Unknown history opcode " + opcode);
        }
    }

    /**
     * History request payload is the day offset (daysAgo) in a single byte for pressure 55 / HRV 57,
     * matching the vendor {@code PressureReq((byte) dayIndex)} / {@code HRVReq((byte) daysAgo)}.
     * One request fetches one whole day; the ring streams all pages for that day by itself.
     */
    public static byte[] historyRequest(int opcode, int daysAgo) {
        if (opcode != 55 && opcode != 57) throw new IllegalArgumentException("Not a day-request opcode " + opcode);
        return command(opcode, daysAgo & 0xff);
    }

    /** BigData history request: 1-byte daysBack payload (temperature 37 / SpO2 42). */
    public static byte[] serialRequest(int action, int daysBack) {
        return envelope(action, new byte[]{(byte) (daysBack & 0xff)});
    }

    /** Sleep main protocol (action 39): 2-byte payload {daysBack, napFlag=1}. */
    public static byte[] sleepRequest(int daysBack) {
        return envelope(39, new byte[]{(byte) (daysBack & 0xff), 1});
    }

    /** Sleep fallback protocol after timeout: 1-byte payload {daysBack}. */
    public static byte[] sleepFallbackRequest(int daysBack) {
        return envelope(39, new byte[]{(byte) (daysBack & 0xff)});
    }

    /**
     * Pressure BigData action 123 request: 5-byte {0x01, le32(dayStartUnixSeconds)}.
     * The timestamp follows the ring wall-clock convention (local date midnight treated as UTC),
     * i.e. {@code date.toEpochDay() * 86400L}.
     */
    public static byte[] pressureBigDataRequest(long dayStartUnixSeconds) {
        return envelope(123, new byte[]{
                0x01,
                (byte) dayStartUnixSeconds,
                (byte) (dayStartUnixSeconds >> 8),
                (byte) (dayStartUnixSeconds >> 16),
                (byte) (dayStartUnixSeconds >> 24)
        });
    }

    /** BigData request envelope without payload: {@code BC id 00 00 FF FF}. */
    public static byte[] bigDataRequest(int id) {
        byte[] frame = new byte[6];
        frame[0] = (byte) 0xbc;
        frame[1] = (byte) id;
        frame[2] = 0;
        frame[3] = 0;
        frame[4] = (byte) 0xff;
        frame[5] = (byte) 0xff;
        return frame;
    }

    static byte[] envelope(int action, byte[] data) {
        byte[] frame = new byte[data.length + 6];
        frame[0] = (byte) 0xbc;
        frame[1] = (byte) action;
        frame[2] = (byte) data.length;
        frame[3] = (byte) (data.length >> 8);
        System.arraycopy(data, 0, frame, 6, data.length);
        int crc = serialCrc(frame);
        frame[4] = (byte) crc;
        frame[5] = (byte) (crc >> 8);
        return frame;
    }

    static int serialCrc(byte[] frame) {
        int crc = 0xffff;
        for (int i = 6; i < frame.length; i++) {
            crc ^= frame[i] & 255;
            for (int bit = 0; bit < 8; bit++)
                crc = (crc >>> 1) ^ ((crc & 1) == 1 ? 0xa001 : 0);
        }
        return crc;
    }

    static int le16(byte[] frame, int pos) {
        return (frame[pos] & 255) | ((frame[pos + 1] & 255) << 8);
    }

    /**
     * Battery reply (opcode 3). Evidence BatteryRsp / 02 §5:
     * payload[0]=percent, payload[1]==1 means charging → frame[1], frame[2].
     */
    public static final class Battery {
        public final int percent;
        public final boolean charging;

        public Battery(int percent, boolean charging) {
            this.percent = percent;
            this.charging = charging;
        }
    }

    public static Battery batteryInfo(byte[] frame) {
        requireReply(frame, 3);
        int percent = frame[1] & 255;
        if (percent > 100) throw new IllegalArgumentException("Invalid battery percentage " + percent);
        boolean charging = frame.length > 2 && (frame[2] & 255) == 1;
        return new Battery(percent, charging);
    }

    public static int battery(byte[] frame) {
        return batteryInfo(frame).percent;
    }

    public static int todaySteps(byte[] frame) {
        requireReply(frame, 72);
        return ((frame[1] & 255) << 16) | ((frame[2] & 255) << 8) | (frame[3] & 255);
    }

    static void requireReply(byte[] frame, int opcode) {
        if (!matches(frame, opcode)) throw new IllegalArgumentException("Invalid frame for opcode " + opcode);
        if (errorCode(frame) >= 0) throw new IllegalArgumentException("Ring error " + errorCode(frame));
    }
}
