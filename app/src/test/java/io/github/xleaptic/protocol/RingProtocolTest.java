package io.github.xleaptic.protocol;

import static org.junit.Assert.*;

import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class RingProtocolTest {
    private static final ZonedDateTime ANCHOR = ZonedDateTime.parse("2026-12-03T12:34:56+08:00[Asia/Shanghai]");

    @Test public void encodesWallClockAndDeviceEpoch() {
        byte[] clock = RingProtocol.clock(ANCHOR);
        assertArrayEquals(new byte[]{1, 0x26, 0x12, 3, 0x12, 0x34, 0x56, 0}, Arrays.copyOf(clock, 8));
        assertEquals((byte) 0xd8, clock[15]);
        byte[] hr = RingProtocol.historyRequest(21, ANCHOR.toLocalDate(), 1);
        assertArrayEquals(new byte[]{21, (byte) 0x80, 0x5f, 0x0f, 0x6b}, Arrays.copyOf(hr, 5));
        // v0.6.2: every history request carries the vendor day payload, never an empty envelope.
        assertArrayEquals(new byte[]{55, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 57},
                RingProtocol.historyRequest(55, ANCHOR.toLocalDate(), 2));
        assertArrayEquals(new byte[]{57, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 59},
                RingProtocol.command(57, 2));
        assertArrayEquals(RingProtocol.command(57, 2), RingProtocol.historyRequest(57, ANCHOR.toLocalDate(), 2));
        assertArrayEquals(RingProtocol.command(55, 2), RingProtocol.historyRequest(55, 2));

        // BigData 37/42: 1-byte daysBack payload. CRC16-Modbus({02}) = 0x813E -> LE 3E 81.
        assertArrayEquals(new byte[]{(byte) 0xbc, 0x25, 1, 0, 0x3e, (byte) 0x81, 2}, RingProtocol.serialRequest(37, 2));
        assertArrayEquals(new byte[]{(byte) 0xbc, 0x25, 1, 0, (byte) 0xbf, 0x40, 0}, RingProtocol.serialRequest(37, 0));
        assertArrayEquals(new byte[]{(byte) 0xbc, 0x2a, 1, 0, 0x3e, (byte) 0x81, 2}, RingProtocol.serialRequest(42, 2));
        // Sleep main protocol {daysBack, 1}; fallback protocol {daysBack}.
        assertArrayEquals(new byte[]{(byte) 0xbc, 0x27, 2, 0, (byte) 0xc0, 0x70, 0, 1}, RingProtocol.sleepRequest(0));
        byte[] fallback = RingProtocol.sleepFallbackRequest(2);
        assertEquals(7, fallback.length);
        assertEquals((byte) 0xbc, fallback[0]);
        assertEquals(0x27, fallback[1] & 255);
        assertEquals(1, fallback[2] & 255);
        assertEquals(2, fallback[6] & 255);
        assertArrayEquals(new byte[]{(byte) 0xbc, 39, 0, 0, (byte) 0xff, (byte) 0xff}, RingProtocol.bigDataRequest(39));

        // Pressure BigData 123: 5-byte {0x01, le32(dayStartUnixSeconds)}, total frame 11 bytes.
        long ts = ANCHOR.toLocalDate().minusDays(2).toEpochDay() * 86_400L;
        byte[] pressure123 = RingProtocol.pressureBigDataRequest(ts);
        assertEquals(11, pressure123.length);
        assertEquals((byte) 0xbc, pressure123[0]);
        assertEquals(0x7b, pressure123[1] & 255);
        assertEquals(5, pressure123[2] & 255);
        assertEquals(0, pressure123[3] & 255);
        assertEquals(1, pressure123[6] & 255);
        for (int i = 0; i < 4; i++) assertEquals((byte) (ts >> (8 * i)), pressure123[7 + i]);
        assertEquals(RingProtocol.serialCrc(pressure123), RingProtocol.le16(pressure123, 4));
    }

    @Test public void singleRepliesFilterCorruptionAndSeparateDeviceErrors() {
        byte[] battery = RingProtocol.command(3, 76, 1);
        assertEquals(76, RingProtocol.battery(battery));
        assertEquals(-1, RingProtocol.errorCode(battery));
        battery[4] ^= 1;
        assertFalse(RingProtocol.matches(battery, 3));
        byte[] error = RingProtocol.command(0x83, 6);
        assertTrue(RingProtocol.matches(error, 3));
        assertEquals(6, RingProtocol.errorCode(error));
        assertEquals(4660, RingProtocol.todaySteps(RingProtocol.command(72, 0, 0x12, 0x34)));
    }

    @Test public void heartRateAnchorsToFirstDeviceTimeAndFinishesOnFirstDataPage() {
        HistoryReply hr = new HistoryReply(21, 1, ANCHOR);
        assertFalse(hr.accept(RingProtocol.command(21, 0, 2, 10)));
        // 00:20 in the ring's local-wall-clock epoch.
        assertTrue(hr.accept(RingProtocol.command(21, 1, 0x30, 0x64, 0x0f, 0x6b, 67, 0, 71)));
        assertEquals(2, hr.samples.size());
        assertSample(hr.samples.get(0), Sample.HEART_RATE, 1, 20, 67);
        assertSample(hr.samples.get(1), Sample.HEART_RATE, 1, 40, 71);
    }

    @Test public void heartRateMultiPacketHistoryDecodesAllPagesAndFinishes() {
        // 24 frames: index 0 header (count=24, interval=4 min), index 1 timestamp + 9 values,
        // index 2..23 pure 13-value pages. Their value bytes must NOT be parsed as timestamps.
        ZonedDateTime anchor = ZonedDateTime.parse("2026-12-03T22:00:00+08:00[Asia/Shanghai]");
        HistoryReply hr = new HistoryReply(21, 0, anchor);
        assertFalse(hr.accept(RingProtocol.command(21, 0, 24, 4)));
        assertEquals(24, hr.total());
        long seconds = anchor.toLocalDate().atStartOfDay().toEpochSecond(java.time.ZoneOffset.UTC) + 8 * 60L;
        byte[] first = new byte[16];
        first[0] = 21; first[1] = 1;
        first[2] = (byte) seconds; first[3] = (byte) (seconds >> 8);
        first[4] = (byte) (seconds >> 16); first[5] = (byte) (seconds >> 24);
        for (int i = 0; i < 9; i++) first[6 + i] = (byte) (60 + i);
        first[15] = checksum(first);
        assertFalse(hr.accept(first));
        for (int index = 2; index < 24; index++) {
            byte[] page = new byte[16];
            page[0] = 21; page[1] = (byte) index;
            // Every payload byte (including positions 2..5) is a heart-rate value. Read as an epoch
            // timestamp those four bytes point to 2011, so the old date check dropped the page.
            for (int j = 2; j < 15; j++) page[j] = (byte) (70 + (index + j) % 20);
            page[15] = checksum(page);
            boolean last = index == 23;
            assertEquals(last, hr.accept(page));
        }
        assertEquals(24, hr.packets());
        assertEquals(0, hr.skippedPackets());
        assertEquals(0, hr.gaps());
        // 9 + 22 * 13 = 295 slots spaced 4 minutes from 00:08.
        assertEquals(295, hr.samples.size());
        assertSample(hr.samples.get(0), Sample.HEART_RATE, 0, 8, 60);
        assertSample(hr.samples.get(1), Sample.HEART_RATE, 0, 12, 61);
        assertSample(hr.samples.get(8), Sample.HEART_RATE, 0, 40, 68);
        // First slot of page 2 continues the stream immediately after page 1.
        assertSample(hr.samples.get(9), Sample.HEART_RATE, 0, 44, 74);
        Sample last = hr.samples.get(294);
        assertSample(last, Sample.HEART_RATE, 0, 8 + 294 * 4, 87);
    }

    private static byte checksum(byte[] frame) {
        int sum = 0;
        for (int i = 0; i < 15; i++) sum += frame[i];
        return (byte) sum;
    }

    @Test public void pressureReadsDaysAgoAtFrame2AndThirteenValueBytesAfterFirstPage() {
        // Header {0, count=3, interval=30}; index 1 {1, daysAgo, 12 values}; index >=2 {idx, 13 values}.
        HistoryReply pressure = new HistoryReply(55, 0, ANCHOR);
        assertFalse(pressure.accept(RingProtocol.command(55, 0, 3, 30)));
        assertFalse(pressure.accept(RingProtocol.command(55, 1, 0,
                10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21)));
        assertTrue(pressure.accept(RingProtocol.command(55, 2,
                30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42)));
        assertEquals(3, pressure.total());
        assertEquals(0, pressure.gaps());
        assertEquals(25, pressure.samples.size());
        assertSample(pressure.samples.get(0), Sample.PRESSURE, 0, 0, 10);
        assertSample(pressure.samples.get(11), Sample.PRESSURE, 0, 330, 21);
        // index 2 starts with value 30 at stream slot 12 -> 12 * 30 = 360 min (old from=3 read 31).
        assertSample(pressure.samples.get(12), Sample.PRESSURE, 0, 360, 30);
        assertSample(pressure.samples.get(24), Sample.PRESSURE, 0, 720, 42);
    }

    @Test public void pressureDefaultsThirtyMinuteIntervalWhenHeaderRangeIsZero() {
        HistoryReply pressure = new HistoryReply(55, 0, ANCHOR);
        pressure.accept(RingProtocol.command(55, 0, 2, 0));
        pressure.accept(RingProtocol.command(55, 1, 0, 31));
        assertEquals(30, pressure.intervalMinutes());
        assertEquals(1, pressure.samples.size());
        assertSample(pressure.samples.get(0), Sample.PRESSURE, 0, 0, 31);
    }

    @Test public void pressureHeaderCountZeroFinishesImmediatelyAndCountOneWaits() {
        HistoryReply empty = new HistoryReply(55, 0, ANCHOR);
        assertTrue(empty.accept(RingProtocol.command(55, 0, 0, 30)));
        assertTrue(empty.samples.isEmpty());

        HistoryReply one = new HistoryReply(55, 0, ANCHOR);
        assertFalse(one.accept(RingProtocol.command(55, 0, 1, 30)));
        assertFalse(one.accept(RingProtocol.command(55, 1, 0, 40)));
        assertTrue(one.accept(RingProtocol.command(55, 0xff)));
        assertEquals(1, one.samples.size());
    }

    @Test public void pressureResponseDaysAgoOwnsSampleDate() {
        HistoryReply pressure = new HistoryReply(55, 0, ANCHOR);
        assertFalse(pressure.accept(RingProtocol.command(55, 0, 2, 30)));
        assertTrue(pressure.accept(RingProtocol.command(55, 1, 1, 39)));
        assertEquals(1, pressure.samples.size());
        assertSample(pressure.samples.get(0), Sample.PRESSURE, 1, 0, 39);
    }

    @Test public void pressureTodaySlotsAfterNowAreDroppedGolden() {
        // T19（golden）：今天完整 48 槽（每 30 分钟）全为真实值，ANCHOR=12:34:56 → 只保留槽位时刻 <= now
        // 的前 26 个（i=0..25，最晚 12:30，值 26）；i>=26（13:00 起）为「未来桶」，解码阶段即丢弃。
        HistoryReply pressure = new HistoryReply(55, 0, ANCHOR);
        assertFalse(pressure.accept(RingProtocol.command(55, 0, 5, 30)));
        assertFalse(pressure.accept(RingProtocol.command(55, 1, 0,
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)));
        assertFalse(pressure.accept(RingProtocol.command(55, 2,
                13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25)));
        assertFalse(pressure.accept(RingProtocol.command(55, 3,
                26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38)));
        assertTrue(pressure.accept(RingProtocol.command(55, 4,
                39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51)));
        assertEquals(26, pressure.samples.size());
        assertSample(pressure.samples.get(0), Sample.PRESSURE, 0, 0, 1);
        assertSample(pressure.samples.get(25), Sample.PRESSURE, 0, 750, 26);
        for (Sample s : pressure.samples)
            assertTrue(s.startMillis <= ANCHOR.toInstant().toEpochMilli());
    }

    @Test public void hrvSplitArrayReadsTwoPacketsWithDifferentOffsets() {
        // 57 index 1: offset byte at frame[2], values from frame[3]; index > 1: values from frame[2].
        HistoryReply hrv = new HistoryReply(57, 1, ANCHOR);
        hrv.accept(RingProtocol.command(57, 0, 3, 60));
        hrv.accept(RingProtocol.command(57, 1, 1, 52, 0, 53, 0));
        hrv.accept(RingProtocol.command(57, 2, 54));
        assertEquals(3, hrv.samples.size());
        assertSample(hrv.samples.get(0), Sample.HRV, 1, 0, 52);
        assertSample(hrv.samples.get(1), Sample.HRV, 1, 60, 53);
        // packet 2 starts at stream index 12; paired 2-byte decoding → 12/2 = 6 slots → 6 * 60 = 360 min.
        assertSample(hrv.samples.get(2), Sample.HRV, 1, 360, 54);
    }

    @Test public void hrvAlsoSupportsSingleByteFormat() {
        HistoryReply hrv = new HistoryReply(57, 1, ANCHOR);
        hrv.accept(RingProtocol.command(57, 0, 2, 30, 1));
        hrv.accept(RingProtocol.command(57, 1, 1, 49, 0, 50, 0, 51, 0, 52, 0));
        assertEquals(4, hrv.samples.size());
        assertSample(hrv.samples.get(3), Sample.HRV, 1, 90, 52);
    }

    @Test public void hrvOfficialHeaderLayoutAndResponseDaysAgoDate() {
        // Header {0, total=3, interval=60, startInterval=0} -> default 60.
        HistoryReply hrv = new HistoryReply(57, 0, ANCHOR);
        assertFalse(hrv.accept(RingProtocol.command(57, 0, 3, 60, 0)));
        assertEquals(60, hrv.intervalMinutes());
        assertEquals(3, hrv.total());
        // First data packet frame[2] is response daysAgo (1), values start at frame[3] (12 bytes).
        assertFalse(hrv.accept(RingProtocol.command(57, 1, 1,
                52, 0, 53, 0, 0, 0, 0, 0, 0, 0, 0, 0)));
        assertTrue(hrv.accept(RingProtocol.command(57, 0xff)));
        assertEquals(2, hrv.samples.size());
        // Date follows response daysAgo (today - 1), not request offset 0.
        assertSample(hrv.samples.get(0), Sample.HRV, 1, 0, 52);
        assertSample(hrv.samples.get(1), Sample.HRV, 1, 60, 53);

        // startInterval != 0 selects frame[3] as interval; frame[4]==0 defaults 60.
        HistoryReply explicit = new HistoryReply(57, 0, ANCHOR);
        explicit.accept(RingProtocol.command(57, 0, 2, 30, 1));
        assertEquals(30, explicit.intervalMinutes());
    }

    @Test public void hrvPairedLayoutLocksOnFirstPacketAndMergesSparsePairs() {
        // Header count=2, interval=30 -> slot distance max(1, 30/5)*5 = 30.
        HistoryReply hrv = new HistoryReply(57, 0, ANCHOR);
        assertFalse(hrv.accept(RingProtocol.command(57, 0, 2, 30, 1)));
        // 12 bytes = 6 pairs: (16,0)->16, (0,20)->20, (16,1)->272>255->0, (0,0)->0,
        // (25,0)->25, (0,30)->30. Layout locks to paired even if later packets look dense.
        byte[] page = new byte[16];
        page[0] = 57; page[1] = 1; page[2] = 1;
        byte[] values = {16, 0, 0, 20, 16, 1, 0, 0, 25, 0, 0, 30};
        System.arraycopy(values, 0, page, 3, 12);
        page[15] = checksum(page);
        assertTrue(hrv.accept(page));
        assertEquals(4, hrv.samples.size());
        assertSample(hrv.samples.get(0), Sample.HRV, 1, 0, 16);
        assertSample(hrv.samples.get(1), Sample.HRV, 1, 30, 20);
        assertSample(hrv.samples.get(2), Sample.HRV, 1, 120, 25);
        assertSample(hrv.samples.get(3), Sample.HRV, 1, 150, 30);
        assertEquals(0, hrv.skippedPackets()); // response daysAgo=1 owns date, no packet skipped
    }

    @Test public void hrvSingleValueLayoutWhenFirstPacketHasDensePairs() {
        HistoryReply hrv = new HistoryReply(57, 0, ANCHOR);
        assertFalse(hrv.accept(RingProtocol.command(57, 0, 2, 60, 1)));
        // 12 non-zero bytes -> zeroPairs 0 < 5 -> single-value layout (12 samples, 60 min each).
        byte[] page = new byte[16];
        page[0] = 57; page[1] = 1; page[2] = 0;
        for (int i = 0; i < 12; i++) page[3 + i] = (byte) (40 + i);
        page[15] = checksum(page);
        assertTrue(hrv.accept(page));
        assertEquals(12, hrv.samples.size());
        assertSample(hrv.samples.get(0), Sample.HRV, 0, 0, 40);
        assertSample(hrv.samples.get(11), Sample.HRV, 0, 660, 51);
    }

    @Test public void hrvHeaderCountZeroFinishesCountOneWaitsForTerminator() {
        HistoryReply empty = new HistoryReply(57, 0, ANCHOR);
        assertTrue(empty.accept(RingProtocol.command(57, 0, 0, 60, 0)));
        assertEquals(60, empty.intervalMinutes());
        assertTrue(empty.samples.isEmpty());

        HistoryReply one = new HistoryReply(57, 0, ANCHOR);
        assertFalse(one.accept(RingProtocol.command(57, 0, 1, 60, 0)));
        assertFalse(one.accept(RingProtocol.command(57, 1, 0, 50, 0, 0, 0, 0, 0, 51, 0, 0, 0)));
        assertTrue(one.accept(RingProtocol.command(57, 0xff)));
        assertEquals(2, one.samples.size());
    }

    @Test public void heartRateCountOneWaitsAndDateMismatchStillWritesNineValues() {
        long ts = ANCHOR.toLocalDate().minusDays(1).atStartOfDay().toEpochSecond(java.time.ZoneOffset.UTC); // yesterday 00:00
        byte[] page1 = new byte[16];
        page1[0] = 21; page1[1] = 1;
        page1[2] = (byte) ts; page1[3] = (byte) (ts >> 8);
        page1[4] = (byte) (ts >> 16); page1[5] = (byte) (ts >> 24);
        for (int i = 0; i < 9; i++) page1[6 + i] = (byte) (50 + i);
        page1[15] = checksum(page1);
        byte[] page2 = new byte[16];
        page2[0] = 21; page2[1] = 2;
        for (int j = 2; j < 15; j++) page2[j] = (byte) (80 + (j - 2));
        page2[15] = checksum(page2);

        // Timestamp points to yesterday 00:00 (date mismatch), but request asks today; the 9 values
        // must still enter the stream so page2 starts at slot 9 instead of shifting earlier.
        ZonedDateTime anchor = ANCHOR;
        HistoryReply hr = new HistoryReply(21, 0, anchor);
        assertFalse(hr.accept(RingProtocol.command(21, 0, 3, 10)));
        assertFalse(hr.accept(page1));
        assertTrue(hr.accept(page2));
        assertEquals(1, hr.skippedPackets());
        assertEquals(0, hr.gaps());
        assertEquals(22, hr.samples.size());
        assertSample(hr.samples.get(0), Sample.HEART_RATE, 0, 0, 50);
        assertSample(hr.samples.get(8), Sample.HEART_RATE, 0, 80, 58);
        assertSample(hr.samples.get(9), Sample.HEART_RATE, 0, 90, 80);
        assertSample(hr.samples.get(21), Sample.HEART_RATE, 0, 210, 92);

        // count==1 header does not finish early; data waits for 0xFF/quiet close.
        HistoryReply countOne = new HistoryReply(21, 0, anchor);
        assertFalse(countOne.accept(RingProtocol.command(21, 0, 1, 10)));
        assertEquals(0, countOne.samples.size());
    }

    @Test public void stepSegmentsUseLittleEndianCountsAndSumRepeatedIntervals() {
        HistoryReply steps = new HistoryReply(67, 1, ANCHOR);
        steps.accept(RingProtocol.command(67, 0xf0, 0, 1));
        steps.accept(RingProtocol.command(67, 0x26, 0x12, 0x02, 3, 0, 2, 0, 0, 0x0a, 1));
        assertTrue(steps.accept(RingProtocol.command(67, 0x26, 0x12, 0x02, 3, 1, 2, 0, 0, 2, 0)));
        assertEquals(1, steps.samples.size());
        Sample slot = steps.samples.get(0);
        assertSample(slot, Sample.STEPS, 1, 45, 268);
        assertEquals(15 * 60_000L, slot.endMillis - slot.startMillis);
    }

    @Test public void serialFramesSurviveFragmentedHeaderAndMarkerInBody() {
        byte[] temperature = RingProtocol.envelope(37, new byte[]{1, 30, (byte) 0xbc, 0, (byte) 150});
        byte[] oxygenDay = new byte[49];
        oxygenDay[0] = 2;
        oxygenDay[3] = 97;
        oxygenDay[4] = 98;
        byte[] oxygen = RingProtocol.envelope(42, oxygenDay);
        SerialHistory serial = new SerialHistory();
        assertTrue(serial.feed(Arrays.copyOf(temperature, 2)).isEmpty());
        assertTrue(serial.feed(Arrays.copyOfRange(temperature, 2, 8)).isEmpty());
        byte[] tail = new byte[temperature.length - 8 + oxygen.length];
        System.arraycopy(temperature, 8, tail, 0, temperature.length - 8);
        System.arraycopy(oxygen, 0, tail, temperature.length - 8, oxygen.length);
        List<byte[]> frames = serial.feed(tail);
        assertEquals(2, frames.size());
        List<Sample> temps = SerialHistory.decode(frames.get(0), ANCHOR);
        assertEquals(2, temps.size());
        assertSample(temps.get(0), Sample.TEMPERATURE, 1, 0, 38.8);
        assertSample(temps.get(1), Sample.TEMPERATURE, 1, 60, 35.0);
        List<Sample> oxygenSamples = SerialHistory.decode(frames.get(1), ANCHOR);
        assertEquals(1, oxygenSamples.size());
        assertSample(oxygenSamples.get(0), Sample.SPO2, 2, 60, 97);
        temperature[4] ^= 1;
        // v0.6.1: a CRC-broken frame is dropped on its own; it no longer throws and loses neighbours.
        SerialHistory noisy = new SerialHistory();
        assertTrue(noisy.feed(temperature).isEmpty());
        assertEquals(1, noisy.badFrames());
    }

    @Test public void crcBadFrameIsDroppedWithoutLosingNeighbours() {
        byte[] good = RingProtocol.envelope(37, new byte[]{1, 30, 30});
        byte[] broken = RingProtocol.envelope(42, new byte[49]);
        broken[4] ^= 1;
        List<byte[]> frames = new SerialHistory().feed(concat(good, broken, good));
        assertEquals(2, frames.size());
        assertEquals(37, frames.get(0)[1] & 255);
        assertEquals(37, frames.get(1)[1] & 255);
    }

    @Test public void emptyAndNoDataSerialFramesDecodeToNothingWithoutThrowing() {
        assertTrue(SerialHistory.decode(RingProtocol.envelope(39, new byte[0]), ANCHOR).isEmpty());
        // day count only, no day records
        assertTrue(SerialHistory.decode(RingProtocol.envelope(39, new byte[]{2}), ANCHOR).isEmpty());
        assertTrue(SerialHistory.decode(RingProtocol.envelope(62, new byte[]{0}), ANCHOR).isEmpty());
        assertTrue(SerialHistory.decode(RingProtocol.envelope(42, new byte[]{0}), ANCHOR).isEmpty());
        // temperature header only is empty; interval==0 falls back to 30 minutes instead of throwing
        assertTrue(SerialHistory.decode(RingProtocol.envelope(37, new byte[]{0}), ANCHOR).isEmpty());
        List<Sample> tempFallback = SerialHistory.decode(
                RingProtocol.envelope(37, new byte[]{0, 0, 30, 40}), ANCHOR);
        assertEquals(2, tempFallback.size());
        assertEquals(23.0, tempFallback.get(0).value, 0.01);
        assertEquals(24.0, tempFallback.get(1).value, 0.01);
        assertEquals(30 * 60_000L, tempFallback.get(1).startMillis - tempFallback.get(0).startMillis);
    }

    @Test public void malformedSleepRecordIsSkippedButEarlierRecordsSurvive() {
        // frame[6]=day count; record 1: daysAgo=0 (wakes today), length=8, 23:58→00:00 in two
        // 1-minute stages, followed by a record whose length overruns the frame (must be dropped).
        byte[] payload = {1, 0, 8, (byte) 0x9e, 5, 0, 0, 2, 1, 3, 1, 9, 0x7f, 1};
        List<Sample> stages = SerialHistory.decode(RingProtocol.envelope(39, payload), ANCHOR);
        assertEquals(2, stages.size());
        assertSample(stages.get(0), Sample.SLEEP, 1, 1438, 2);
        assertEquals(ANCHOR.toLocalDate(), stages.get(0).wakeDate);
        assertEquals(ANCHOR.toLocalDate(), stages.get(1).wakeDate);
        // invalid wake endMinute > 1440 is skipped and does not throw (startMinute is ignored now)
        byte[] badWindow = {1, 1, 8, (byte) 0xa0, 0x0f, (byte) 0xa1, 0x05, 2, 5, 2, 5};
        assertTrue(SerialHistory.decode(RingProtocol.envelope(39, badWindow), ANCHOR).isEmpty());
    }

    @Test public void sleepOfficialTimeUsesWakeEndMinuteMinusStageTotals() {
        // daysAgo=0 wakes today; endMinute=00:05; stages 4+6=10 min; startMinute field is garbage
        // (0x0fa0) and must be ignored: bedTime = 00:05 - 10 min = previous day 23:55.
        byte[] payload = {1, 0, 8, (byte) 0xa0, 0x0f, 5, 0, 3, 4, 2, 6};
        List<Sample> stages = SerialHistory.decode(RingProtocol.envelope(39, payload), ANCHOR);
        assertEquals(2, stages.size());
        assertSample(stages.get(0), Sample.SLEEP, 1, 1435, 3);
        assertSample(stages.get(1), Sample.SLEEP, 1, 1439, 2);
        assertEquals(ANCHOR.toLocalDate(), stages.get(0).wakeDate);
    }

    @Test public void stepsTolerateDuplicatePacketsAndBadDates() {
        HistoryReply steps = new HistoryReply(67, 1, ANCHOR);
        steps.accept(RingProtocol.command(67, 0xf0, 0, 1));
        steps.accept(RingProtocol.command(67, 0x26, 0x12, 0x02, 3, 0, 2, 0, 0, 0x0a, 1));
        // duplicate of packet 0 is ignored instead of throwing "Unexpected steps packet"
        assertFalse(steps.accept(RingProtocol.command(67, 0x26, 0x12, 0x02, 3, 0, 2, 0, 0, 0x0a, 1)));
        // packet 1 carries the wrong day: dropped, but it still ends the reply (index == count - 1)
        assertTrue(steps.accept(RingProtocol.command(67, 0x26, 0x12, 0x05, 3, 1, 2, 0, 0, 2, 0)));
        assertEquals(2, steps.skippedPackets());
        assertEquals(1, steps.samples.size());
        assertSample(steps.samples.get(0), Sample.STEPS, 1, 45, 266);
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] out = new byte[total];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }

    @Test public void sleepAndNapRetainOvernightWakeDateAndStageDurations() {
        for (int action : new int[]{39, 62}) {
            // daysAgo=0 (wakes today), 23:55 to 00:05, four minutes deep and six minutes light.
            byte[] payload = {1, 0, 8, (byte) 0x9b, 5, 5, 0, 3, 4, 2, 6};
            List<Sample> stages = SerialHistory.decode(RingProtocol.envelope(action, payload), ANCHOR);
            assertEquals(2, stages.size());
            assertSample(stages.get(0), Sample.SLEEP, 1, 1435, 3);
            assertEquals(stages.get(0).endMillis, stages.get(1).startMillis);
            assertEquals(6 * 60_000L, stages.get(1).endMillis - stages.get(1).startMillis);
            assertEquals(ANCHOR.toLocalDate(), stages.get(0).wakeDate);
            assertEquals(ANCHOR.toLocalDate(), stages.get(1).wakeDate);
        }
    }

    private static void assertSample(Sample sample, String metric, int dayOffset, int minute, double value) {
        long time = ANCHOR.toLocalDate().minusDays(dayOffset).atStartOfDay(ANCHOR.getZone())
                .plusMinutes(minute).toInstant().toEpochMilli();
        assertEquals(metric, sample.metric);
        assertEquals(time, sample.startMillis);
        assertEquals(value, sample.value, 0.0001);
    }
}
