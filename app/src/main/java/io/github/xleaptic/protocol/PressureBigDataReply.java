package io.github.xleaptic.protocol;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Parser for BigData action 123 ({@code 0x7B}) pressure replies, mirroring the vendor
 * {@code LargeDataHandler.s0}: frame payload starts at offset 6 with { subtype=1, le32 timestamp,
 * u8 interval, le16 length, value bytes }. The request day/offset is supplied by the caller (the
 * vendor reconstructs a PressureRsp with the requested dayIndex).
 */
public final class PressureBigDataReply {
    private PressureBigDataReply() {}

    public static final class Data {
        public final long timestamp;
        public final int interval;
        public final byte[] values;

        Data(long timestamp, int interval, byte[] values) {
            this.timestamp = timestamp;
            this.interval = interval;
            this.values = values;
        }
    }

    /** Parses and validates one action-123 frame; throws on malformed/unsupported frames. */
    public static Data parse(byte[] frame) {
        if (frame == null || frame.length < 14 || frame[0] != (byte) 0xbc || (frame[1] & 255) != 123)
            throw new IllegalArgumentException("Not a pressure BigData 123 frame");
        if ((frame[6] & 255) != 1)
            throw new IllegalArgumentException("不支持的压力 BigData 子类型 " + (frame[6] & 255));
        long timestamp = RingProtocol.le16(frame, 7)
                | ((long) RingProtocol.le16(frame, 9) << 16);
        int interval = frame[11] & 255;
        int length = RingProtocol.le16(frame, 12);
        if (frame.length < 14 + length)
            throw new IllegalArgumentException("压力 BigData 值长度不足：" + length);
        byte[] values = Arrays.copyOfRange(frame, 14, 14 + length);
        return new Data(timestamp, interval, values);
    }

    /** Decodes values into local pressure samples for the requested day offset. */
    public static List<Sample> decode(byte[] frame, int dayOffset, ZonedDateTime anchor) {
        return decode(parse(frame), dayOffset, anchor);
    }

    public static List<Sample> decode(Data data, int dayOffset, ZonedDateTime anchor) {
        List<Sample> samples = new ArrayList<>();
        int interval = data.interval <= 0 ? 30 : data.interval;
        LocalDate day = anchor.toLocalDate().minusDays(dayOffset);
        long midnight = day.atStartOfDay(anchor.getZone()).toInstant().toEpochMilli();
        long now = anchor.toInstant().toEpochMilli();
        for (int i = 0; i < data.values.length; i++) {
            int minute = i * interval;
            if (minute >= 1440) break;
            int value = data.values[i] & 255;
            if (value == 0) continue;
            long at = midnight + minute * 60_000L;
            if (at > now) continue;
            samples.add(new Sample(Sample.PRESSURE, at, at, value));
        }
        return samples;
    }
}