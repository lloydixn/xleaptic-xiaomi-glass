package io.github.xleaptic.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.time.ZonedDateTime;
import java.util.List;
import org.junit.Test;

/** v0.6.2: SerialHistory frame decoding — temperature 37 raw range/interval, sleep cross-night tolerance. */
public class SerialHistoryTest {
    private static final ZonedDateTime ANCHOR = ZonedDateTime.parse("2026-12-03T12:34:56+08:00[Asia/Shanghai]");

    @Test public void temperatureConvertsEveryNonZeroByteAndSkipsOnlyEmptySlots() {
        // payload: daysAgo=5, interval=30; v==0 is an empty slot, any non-zero -> (v+200)/10.
        // Raw 185@00:00, 190@00:30, 0 skipped@01:00, 200@01:30, 12@02:00 (no 150–220 hard filter).
        byte[] frame = RingProtocol.envelope(37, new byte[]{5, 30, (byte) 185, (byte) 190, 0, (byte) 200, 12});
        List<Sample> out = SerialHistory.decode(frame, ANCHOR);
        assertEquals(4, out.size());
        assertEquals(Sample.TEMPERATURE, out.get(0).metric);
        assertEquals(38.5, out.get(0).value, 0.01);
        assertEquals(39.0, out.get(1).value, 0.01);
        assertEquals(40.0, out.get(2).value, 0.01);
        assertEquals(21.2, out.get(3).value, 0.01);
        assertEquals(out.get(0).startMillis + 30 * 60_000L, out.get(1).startMillis);
        assertEquals(out.get(1).startMillis + 60 * 60_000L, out.get(2).startMillis);
        assertEquals(out.get(2).startMillis + 30 * 60_000L, out.get(3).startMillis);
    }

    @Test public void temperatureMissingIntervalDefaultsToThirtyMinutes() {
        byte[] frame = RingProtocol.envelope(37, new byte[]{0, 0, (byte) 185, (byte) 186});
        List<Sample> out = SerialHistory.decode(frame, ANCHOR);
        assertEquals(2, out.size());
    }

    @Test public void sleepCrossNightRecordTreatsDaysAgoAsWakeDayAndStartsPreviousNight() {
        // daysAgo=0 means the sleep woke today (Dec 3); 23:58→00:00 started the night before.
        byte[] frame = RingProtocol.envelope(39, new byte[]{1, 0, 8, (byte) 0x9e, 5, 0, 0, 3, 1, 2, 1});
        List<Sample> out = SerialHistory.decode(frame, ANCHOR);
        assertEquals(2, out.size());
        assertEquals(Sample.SLEEP, out.get(0).metric);
        assertEquals(ANCHOR.toLocalDate(), out.get(0).wakeDate);
        assertEquals(ANCHOR.toLocalDate().minusDays(1).atTime(23, 58).atZone(ANCHOR.getZone())
                .toInstant().toEpochMilli(), out.get(0).startMillis);
        assertEquals(ANCHOR.toLocalDate().atStartOfDay(ANCHOR.getZone()).toInstant().toEpochMilli(),
                out.get(1).endMillis);
    }

    /**
     * Golden case from the v0.6.2 device diagnostic (frame 39 payload, 161 bytes): three nights
     * daysAgo=2/1/0 with 27+21+23 = 71 stages. The recent night (23:39→08:39, daysAgo=0) used to be
     * dated as starting today and dropped as future sleep, leaving only 48 stages.
     */
    @Test public void diagnosticSleepPayloadKeepsAllThreeNightsAndTheRecentNight() {
        ZonedDateTime anchor = ZonedDateTime.parse("2026-12-27T22:13:00+08:00[Asia/Shanghai]");
        byte[] frame = RingProtocol.envelope(39, hex(
                "03 02 3a 06 00 8f 02 02 1e 03 1f 02 1f 03 09 02"
                + " 18 04 10 02 1d 03 0f 02 21 04 1b 02 21 03"
                + " 10 02 25 04 16 02 1c 03 1a 02 0f 04 1b 02"
                + " 0e 03 0f 02 3a 04 10 02 15 03 14 02 0f 04"
                + " 16 02 13 01 2e 19 00 1c 02 02 14 03 2b 02"
                + " 23 04 0d 02 12 03 09 02 14 04 12 02 22"
                + " 03 26 02 25 04 13 02 14 03 15 02 24 04"
                + " 11 02 1b 03 14 02 13 04 11 02 22 00 32 8b"
                + " 05 07 02 02 1f 03 25 02 21 03 06 02 16"
                + " 04 11 02 0f 03 0f 02 10 04 13 02 36 03 18"
                + " 02 15 04 1d 02 33 04 17 02 0c 05 0b 02"
                + " 34 03 09 05 05 02 19 02 0d"));
        List<Sample> decoded = SerialHistory.decode(frame, anchor);
        assertEquals(71, decoded.size());
        int[] perNight = new int[3];
        for (Sample s : decoded) {
            int daysAgo = (int) java.time.temporal.ChronoUnit.DAYS.between(s.wakeDate, anchor.toLocalDate());
            assertTrue("daysAgo within 0..2", daysAgo >= 0 && daysAgo <= 2);
            perNight[daysAgo]++;
        }
        assertEquals(23, perNight[0]);
        assertEquals(21, perNight[1]);
        assertEquals(27, perNight[2]);

        // Recent night: daysAgo=0 wakes 2026-12-27 08:39, started 2026-12-26 23:39, 540 minutes.
        List<Sample> recent = new java.util.ArrayList<>();
        for (Sample s : decoded) if (s.wakeDate.equals(anchor.toLocalDate())) recent.add(s);
        Sample first = recent.get(0);
        Sample last = recent.get(recent.size() - 1);
        assertEquals(anchor.toLocalDate().minusDays(1).atTime(23, 39).atZone(anchor.getZone())
                .toInstant().toEpochMilli(), first.startMillis);
        assertEquals(anchor.toLocalDate().atTime(8, 39).atZone(anchor.getZone())
                .toInstant().toEpochMilli(), last.endMillis);
        assertEquals(540 * 60_000L, last.endMillis - first.startMillis);

        // Planned-day filter (today + 2 previous days) keeps all 71 stages instead of only 48.
        List<Sample> kept = new java.util.ArrayList<>();
        SerialReply reply = new SerialReply(39, anchor,
                s -> java.time.temporal.ChronoUnit.DAYS.between(s.wakeDate, anchor.toLocalDate()) <= 2,
                kept::add, null);
        reply.feed(frame);
        assertEquals(71, kept.size());
        assertEquals(0, reply.droppedByPlan);
    }

    private static byte[] hex(String text) {
        String[] parts = text.trim().split("\\s+");
        byte[] out = new byte[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = (byte) Integer.parseInt(parts[i], 16);
        return out;
    }

    @Test public void crcMismatchFrameIsDroppedByTheStreamer() {
        byte[] frame = RingProtocol.envelope(37, new byte[]{0, 30, (byte) 185});
        frame[5] = 0; // corrupt CRC low byte
        SerialHistory stream = new SerialHistory();
        List<byte[]> frames = stream.feed(frame);
        assertTrue(frames.isEmpty());
        assertEquals(1, stream.badFrames());
    }
}
