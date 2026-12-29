package io.github.xleaptic.protocol;

import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Collects one complete command reply before exposing its samples.
 *
 * <p>v0.6.2 decoding aligned with the vendor responses:
 * <ul>
 *   <li>HR 21: header count==0 only finishes immediately; count==1 waits for data/0xFF;
 *       index 1 parses the LE32 timestamp for firstMinute and still writes its 9 value bytes even
 *       when the timestamp date differs from the requested date (no stream misalignment).</li>
 *   <li>Pressure 55: index 1 writes 12 value bytes from frame[3] (frame[2] is response daysAgo);
 *       index >= 2 writes 13 value bytes from frame[2]. Date uses the response daysAgo.</li>
 *   <li>HRV 57: header interval follows the vendor rule frame[4]==0 ? 60 : frame[3]; index 1
 *       writes 12 value bytes from frame[3] and locks the paired/single layout once; index >= 2
 *       writes 13 value bytes from frame[2]. Sparse pairs merge a|(b<<8) (>255 -> 0), slots use
 *       max(1, interval/5)*5 minutes, and sample date comes from the response daysAgo.</li>
 * </ul>
 * Missing packets are zero-filled so later samples keep their original slots; duplicates and
 * malformed packets are skipped without discarding the rest of the reply.
 */
public final class HistoryReply {
    private final int opcode;
    private final int dayOffset;
    private final ZonedDateTime anchor;
    private final LocalDate date;
    private final ByteArrayOutputStream data = new ByteArrayOutputStream();
    private final int[] stepCounts = new int[96];
    public final List<Sample> samples = new ArrayList<>();
    private int nextIndex;
    private int count;
    private int interval;
    private int firstMinute;
    private boolean paired;
    private boolean layoutLocked;
    private Integer responseDayOffset;
    private boolean finished;
    private int gaps;
    private int skippedPackets;

    public HistoryReply(int opcode, int dayOffset, ZonedDateTime anchor) {
        if (opcode != 21 && opcode != 55 && opcode != 57 && opcode != 67)
            throw new IllegalArgumentException("Unknown history opcode " + opcode);
        this.opcode = opcode;
        this.dayOffset = dayOffset;
        this.anchor = anchor;
        this.date = anchor.toLocalDate().minusDays(dayOffset);
    }

    /** Reported sampling interval in minutes (0 until the first packet is parsed). */
    public int intervalMinutes() { return interval; }

    /** Total array size reported by the index-0 header packet (0 until the header arrives). */
    public int total() { return count; }

    /** Data packets accepted so far (index 0 is the header). */
    public int packets() { return nextIndex; }

    /** Packets that never arrived and were zero-filled to preserve time slots. */
    public int gaps() { return gaps; }

    /** Packets ignored because they were duplicated, out of range or carried a wrong day. */
    public int skippedPackets() { return skippedPackets; }

    public boolean accept(byte[] frame) {
        if (finished) return true;
        if (!RingProtocol.matches(frame, opcode)) return false;
        RingProtocol.requireReply(frame, opcode);
        int index = frame[1] & 255;
        if (index == 255) return finish();
        if (opcode == 67) return acceptSteps(frame);
        if (index < nextIndex) {
            skippedPackets++;
            return false;
        }
        if (index > nextIndex) {
            if (nextIndex == 0) {
                // The header packet is missing, so count/interval are unknown: ignore this packet.
                skippedPackets++;
                return false;
            }
            fillGap(index);
        }
        nextIndex++;
        if (index == 0) {
            count = frame[2] & 255;
            if (opcode == 57) {
                // HRVRsp: startInterval is frame[4]; when it is 0 the default interval 60 is used.
                int startInterval = frame[4] & 255;
                interval = startInterval == 0 ? 60 : (frame[3] & 255);
                if (interval == 0) interval = 60;
            } else {
                interval = frame[3] & 255;
                if (opcode == 55 && interval == 0) interval = 30;
                if (opcode == 21 && interval == 0) throw new IllegalArgumentException("Missing sampling interval");
            }
            if (count == 0) return finish();
            return false;
        }

        int from;
        if (opcode == 21) {
            // Only packet index 1 carries the 4-byte timestamp; later packets are pure 13-byte value
            // pages (frame[2..14]). A timestamp date mismatch still writes its 9 value bytes so the
            // following 13-byte pages stay aligned; firstMinute is taken from the packet timestamp.
            if (index == 1) {
                long seconds = RingProtocol.le16(frame, 2) | ((long) RingProtocol.le16(frame, 4) << 16);
                LocalDateTime local = LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC);
                if (!date.equals(local.toLocalDate())) skippedPackets++;
                firstMinute = (local.getHour() * 60 + local.getMinute()) / interval * interval;
                from = 6;
            } else {
                from = 2;
            }
        } else if (index == 1) {
            // Index-1 first data packet: frame[2] is the response daysAgo; values start at frame[3].
            responseDayOffset = frame[2] & 255;
            from = 3;
            if (opcode == 57 && !layoutLocked) {
                paired = detectHrvPairs(frame, from, 12);
                layoutLocked = true;
            }
        } else {
            // Index >= 2 data packets carry 13 pure value bytes from frame[2] (pressure and HRV).
            from = 2;
        }
        data.write(frame, from, 15 - from);
        return index == count - 1 && finish();
    }

    /** Zero-fills the byte slots of missing packets between the last accepted index and {@code index}. */
    private void fillGap(int index) {
        gaps += index - nextIndex;
        for (int at = nextIndex; at < index; at++) {
            int width = blockWidth(at);
            for (int i = 0; i < width; i++) data.write(0);
        }
        nextIndex = index;
    }

    /** Bytes each packet contributes to the value stream (the first packet carries the header). */
    private int blockWidth(int at) {
        if (at == 1) return opcode == 21 ? 9 : 12;
        return 13;
    }

    /**
     * Vendor HRVRsp.l layout detection: group bytes into pairs (len/2), count pairs with at least
     * one zero; paired/sparse layout when zeroPairs >= pairs - 1. Locked on the first data packet.
     */
    private static boolean detectHrvPairs(byte[] frame, int from, int length) {
        int pairs = length / 2;
        if (pairs == 0) return false;
        int zeroPairs = 0;
        for (int i = 0; i < pairs; i++) {
            int a = frame[from + i * 2] & 255;
            int b = frame[from + i * 2 + 1] & 255;
            if (a == 0 || b == 0) zeroPairs++;
        }
        return zeroPairs >= pairs - 1;
    }

    private boolean acceptSteps(byte[] frame) {
        if ((frame[1] & 255) == 0xf0) return false;
        int index = frame[5] & 255;
        if (index < nextIndex) {
            skippedPackets++;
            return false;
        }
        if (index > nextIndex) gaps += index - nextIndex;
        nextIndex = index + 1;
        int slot = frame[4] & 255;
        boolean dateOk = frame[1] == RingProtocol.bcd(date.getYear() % 100) && frame[2] == RingProtocol.bcd(date.getMonthValue())
                && frame[3] == RingProtocol.bcd(date.getDayOfMonth());
        if (!dateOk || slot >= stepCounts.length) skippedPackets++;
        else stepCounts[slot] += RingProtocol.le16(frame, 9);
        return index == (frame[6] & 255) - 1 && finish();
    }

    /** Forces decoding of the packets received so far (used when a quiet window closes a reply). */
    public boolean finishQuietly() {
        if (!finished) finish();
        return true;
    }

    private boolean finish() {
        if (opcode == 67) {
            for (int i = 0; i < stepCounts.length; i++) add(Sample.STEPS, i * 15, 15, stepCounts[i], date);
        } else {
            String metric = opcode == 21 ? Sample.HEART_RATE : opcode == 55 ? Sample.PRESSURE : Sample.HRV;
            LocalDate sampleDate = (opcode == 55 || opcode == 57) && responseDayOffset != null
                    ? anchor.toLocalDate().minusDays(responseDayOffset) : date;
            int stepMinutes = opcode == 57 ? Math.max(1, interval / 5) * 5 : interval;
            byte[] stream = data.toByteArray();
            int width = paired ? 2 : 1;
            for (int i = 0; i + width <= stream.length; i += width) {
                int value;
                if (paired) {
                    int a = stream[i] & 255;
                    int b = stream[i + 1] & 255;
                    if (b == 0) value = a;
                    else if (a == 0) value = b;
                    else {
                        int merged = a | (b << 8);
                        value = merged <= 255 ? merged : 0;
                    }
                } else {
                    value = stream[i] & 255;
                }
                add(metric, firstMinute + (i / width) * stepMinutes, 0, value, sampleDate);
            }
        }
        finished = true;
        return true;
    }

    private void add(String metric, int minute, int duration, int value, LocalDate sampleDate) {
        if (value == 0 || minute >= 1440) return;
        long start = sampleDate.atStartOfDay().plusMinutes(minute).atZone(anchor.getZone()).toInstant().toEpochMilli();
        long now = anchor.toInstant().toEpochMilli();
        if (start > now) return;
        long end = Math.min(start + duration * 60_000L, now);
        if (duration > 0 && end == start) return;
        samples.add(new Sample(metric, start, end, value));
    }
}