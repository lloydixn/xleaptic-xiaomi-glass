package io.github.xleaptic.protocol;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Streaming decoder for the ring's separate bulk-transfer GATT characteristic.
 *
 * <p>v0.6.1: a corrupted frame (CRC mismatch or an impossible frame length) is dropped on its own
 * instead of throwing away every frame already decoded from the same notification chunk, and the
 * per-metric decoders skip malformed records/records of unknown length instead of failing the whole
 * request (「能容错的帧不整批丢」).
 */
public final class SerialHistory {
    /** Sanity limit for one serial frame (header + payload); longer headers are treated as noise. */
    private static final int MAX_FRAME = 4096;

    private final byte[] header = new byte[6];
    private byte[] pending;
    private int received;
    private int badFrames;

    public List<byte[]> feed(byte[] fragment) {
        List<byte[]> complete = new ArrayList<>();
        int pos = 0;
        while (pos < fragment.length) {
            if (pending == null) {
                if (received == 0 && fragment[pos] != (byte) 0xbc) {
                    pos++;
                    continue;
                }
                int n = Math.min(header.length - received, fragment.length - pos);
                System.arraycopy(fragment, pos, header, received, n);
                pos += n;
                received += n;
                if (received < header.length) break;
                int payload = RingProtocol.le16(header, 2);
                if (payload > MAX_FRAME) {
                    // A stray 0xbc inside noise: drop the pseudo header and resynchronise on later bytes.
                    badFrames++;
                    received = 0;
                    continue;
                }
                pending = new byte[6 + payload];
                System.arraycopy(header, 0, pending, 0, header.length);
            }
            int n = Math.min(pending.length - received, fragment.length - pos);
            System.arraycopy(fragment, pos, pending, received, n);
            pos += n;
            received += n;
            if (received == pending.length) {
                byte[] frame = pending;
                pending = null;
                received = 0;
                if (RingProtocol.serialCrc(frame) != RingProtocol.le16(frame, 4)) {
                    // Keep the frames already collected from this chunk; only this frame is lost.
                    badFrames++;
                    continue;
                }
                complete.add(frame);
            }
        }
        return complete;
    }

    /** Number of frames dropped because of a CRC error or an impossible header length. */
    public int badFrames() { return badFrames; }

    /** Decodes one complete frame returned by feed(). */
    public static List<Sample> decode(byte[] frame, ZonedDateTime anchor) {
        if (frame.length < 6 || frame[0] != (byte) 0xbc || frame.length != RingProtocol.le16(frame, 2) + 6)
            throw new IllegalArgumentException("Incomplete serial history frame");
        List<Sample> samples = new ArrayList<>();
        if (frame.length == 6) return samples;
        switch (frame[1] & 255) {
            case 39:
            case 62:
                sleep(frame, anchor, samples);
                break;
            case 42:
                // 49-byte day blocks: {daysAgo, 24 × le16 percent}. A truncated trailing block is skipped.
                for (int p = 6; p + 49 <= frame.length; p += 49) {
                    LocalDate day = anchor.toLocalDate().minusDays(frame[p] & 255);
                    for (int h = 0; h < 24; h++) {
                        int value = frame[p + 1 + 2 * h] & 255;
                        if (value != 0) point(samples, Sample.SPO2, day, h * 60, value, anchor);
                    }
                }
                break;
            case 37:
                if (frame.length <= 7) return samples;
                int interval = frame[7] & 255;
                LocalDate day = anchor.toLocalDate().minusDays(frame[6] & 255);
                // Older frames may omit the interval byte → keep the 30 min compatibility fallback.
                if (interval == 0) interval = 30;
                for (int p = 8; p < frame.length; p++) {
                    int value = frame[p] & 255;
                    int minute = (p - 8) * interval;
                    if (minute >= 1440) break;
                    // Official x0: v == 0 is an empty slot, any non-zero byte is (v + 200) / 10 °C.
                    if (value == 0) continue;
                    point(samples, Sample.TEMPERATURE, day, minute, (value + 200) / 10.0, anchor);
                }
                break;
            default:
                throw new IllegalArgumentException("Unknown serial history action " + (frame[1] & 255));
        }
        return samples;
    }

    private static void point(List<Sample> samples, String metric, LocalDate date, int minute,
                              double value, ZonedDateTime anchor) {
        long time = localMillis(date, minute, anchor);
        if (time <= anchor.toInstant().toEpochMilli()) samples.add(new Sample(metric, time, time, value));
    }

    private static long localMillis(LocalDate date, int minute, ZonedDateTime anchor) {
        return date.atStartOfDay().plusMinutes(minute).atZone(anchor.getZone()).toInstant().toEpochMilli();
    }

    private static void sleep(byte[] frame, ZonedDateTime anchor, List<Sample> samples) {
        // The first payload byte precedes the variable-length day records.
        for (int p = 7; p + 2 <= frame.length;) {
            int length = frame[p + 1] & 255;
            int next = p + 2 + length;
            // A malformed record ends this frame: records decoded before it are kept.
            if (length < 4 || length % 2 != 0 || next > frame.length) break;
            // Official o0: daysAgo counts back from the wake day. wakeTime = wakeDate 00:00 +
            // endMinute; bedTime = wakeTime - sum(stage minutes); startMinute is ignored.
            LocalDate wakeDate = anchor.toLocalDate().minusDays(frame[p] & 255);
            int endMinute = RingProtocol.le16(frame, p + 4);
            if (endMinute <= 1440) {
                long totalMinutes = 0;
                for (int s = p + 6; s + 1 < next; s += 2) totalMinutes += frame[s + 1] & 255;
                long wakeTime = localMillis(wakeDate, endMinute, anchor);
                long start = wakeTime - totalMinutes * 60_000L;
                long now = anchor.toInstant().toEpochMilli();
                for (int s = p + 6; s + 1 < next; s += 2) {
                    int stage = frame[s] & 255;
                    if (stage < 2 || stage > 5) stage = 0;
                    long end = start + (frame[s + 1] & 255) * 60_000L;
                    if (end > start && end <= now)
                        samples.add(new Sample(Sample.SLEEP, start, end, stage, wakeDate));
                    start = end;
                }
            }
            p = next;
        }
    }
}