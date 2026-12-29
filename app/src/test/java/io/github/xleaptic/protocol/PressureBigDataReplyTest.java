package io.github.xleaptic.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import org.junit.Test;

/** v0.6.2: BigData action 123 pressure reply parser matching vendor LargeDataHandler.s0. */
public class PressureBigDataReplyTest {
    private static final ZonedDateTime ANCHOR = ZonedDateTime.parse("2026-12-03T12:34:56+08:00[Asia/Shanghai]");

    private static byte[] frame(int subtype, long timestamp, int interval, byte... values) {
        byte[] payload = new byte[8 + values.length];
        payload[0] = (byte) subtype;
        payload[1] = (byte) timestamp;
        payload[2] = (byte) (timestamp >> 8);
        payload[3] = (byte) (timestamp >> 16);
        payload[4] = (byte) (timestamp >> 24);
        payload[5] = (byte) interval;
        payload[6] = (byte) values.length;
        payload[7] = (byte) (values.length >> 8);
        System.arraycopy(values, 0, payload, 8, values.length);
        return RingProtocol.envelope(123, payload);
    }

    @Test public void parsesSubtypeTimestampIntervalAndValuesIntoLocalSamples() {
        byte[] frame = frame(1, 0x12345678L, 30,
                new byte[]{(byte) 35, 0, (byte) 70, (byte) 0, 0, (byte) 90});
        PressureBigDataReply.Data data = PressureBigDataReply.parse(frame);
        assertEquals(0x12345678L, data.timestamp);
        assertEquals(30, data.interval);
        assertEquals(6, data.values.length);

        List<Sample> out = PressureBigDataReply.decode(frame, 1, ANCHOR);
        assertEquals(3, out.size());
        long day = ANCHOR.toLocalDate().minusDays(1).atStartOfDay(ANCHOR.getZone()).toInstant().toEpochMilli();
        assertEquals(Sample.PRESSURE, out.get(0).metric);
        assertEquals(day, out.get(0).startMillis);
        assertEquals(35, out.get(0).value, 0.001);
        assertEquals(day + 60 * 60_000L, out.get(1).startMillis);
        assertEquals(70, out.get(1).value, 0.001);
        assertEquals(day + 150 * 60_000L, out.get(2).startMillis);
        assertEquals(90, out.get(2).value, 0.001);
    }

    @Test public void zeroIntervalDefaultsToThirtyMinutesAndEmptyValuesYieldNothing() {
        byte[] frame = frame(1, 0, 0, (byte) 20, (byte) 30);
        List<Sample> out = PressureBigDataReply.decode(frame, 0, ANCHOR);
        assertEquals(2, out.size());
        assertEquals(30 * 60_000L, out.get(1).startMillis - out.get(0).startMillis);

        byte[] empty = frame(1, 0, 30);
        assertTrue(PressureBigDataReply.decode(empty, 0, ANCHOR).isEmpty());
    }

    @Test public void todaySlotsAfterNowAreDroppedGolden() {
        // T19（golden）：今天 48 个 30 分钟槽全为真实值，anchor=12:34:56 → 只保留槽位时刻 <= now 的
        // 前 26 个（i=0..25，最晚 12:30）；i>=26（13:00 起）属「未来桶」，解码阶段即丢弃。
        byte[] values = new byte[48];
        for (int i = 0; i < values.length; i++) values[i] = (byte) (i + 1);
        List<Sample> out = PressureBigDataReply.decode(frame(1, 0, 30, values), 0, ANCHOR);
        assertEquals(26, out.size());
        long midnight = ANCHOR.toLocalDate().atStartOfDay(ANCHOR.getZone()).toInstant().toEpochMilli();
        assertEquals(midnight, out.get(0).startMillis);
        assertEquals(midnight + 750 * 60_000L, out.get(25).startMillis);
        assertEquals(26, out.get(25).value, 0.001);
        for (Sample s : out) assertTrue(s.startMillis <= ANCHOR.toInstant().toEpochMilli());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsWrongSubtype() {
        PressureBigDataReply.parse(frame(2, 0, 30, (byte) 40));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsTruncatedValueArray() {
        byte[] payload = new byte[10];
        payload[0] = 1;
        payload[5] = 30;
        payload[6] = 50; // declares 50 values but only 2 bytes follow
        PressureBigDataReply.parse(RingProtocol.envelope(123, payload));
    }
}