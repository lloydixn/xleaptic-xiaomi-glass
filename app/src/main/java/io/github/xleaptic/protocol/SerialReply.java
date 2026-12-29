package io.github.xleaptic.protocol;

import java.time.ZonedDateTime;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * State machine for one serial-history request (sleep/nap 39+62, SpO2 42, temperature 37).
 *
 * <p>v0.6.1: extracted from {@code RingClient.serial()} so the reply rules are unit-testable. It
 * tolerates bad frames and decode errors per frame, keeps the samples that pass the planned-day
 * filter, and reports whether the reply may be closed by a quiet window — the firmware may answer
 * with only the main-sleep frame (39) and never send a nap frame (62), so waiting for both would
 * stall the request until its 20 s timeout and drop the night's sleep.
 */
public final class SerialReply {
    private final int action;
    private final ZonedDateTime anchor;
    private final Predicate<Sample> keep;
    private final Consumer<Sample> sink;
    private final SyncReport.Row row;
    private final SerialHistory decoder = new SerialHistory();
    private boolean mainSeen, napSeen;
    /** Samples decoded but rejected by the planned-day filter (kept apart from decode failures). */
    public int droppedByPlan;

    public SerialReply(int action, ZonedDateTime anchor, Predicate<Sample> keep, Consumer<Sample> sink,
                       SyncReport.Row row) {
        this.action = action;
        this.anchor = anchor;
        this.keep = keep;
        this.sink = sink;
        this.row = row;
    }

    /**
     * Feeds one notification chunk. Only sleep/nap (39/62) completes on both frame kinds; actions
     * 37/42 always return false and are closed by the RingClient 900 ms quiet window so all
     * day frames the firmware sends for one request are retained.
     */
    public boolean feed(byte[] chunk) {
        int badBefore = decoder.badFrames();
        List<byte[]> frames = decoder.feed(chunk);
        if (row != null && decoder.badFrames() > badBefore) {
            row.note("丢弃 CRC 错误帧 " + (decoder.badFrames() - badBefore) + " 个");
        }
        for (byte[] frame : frames) {
            int code = frame[1] & 255;
            if (row != null) {
                row.frames++;
                row.sawCode(code);
                if (frame.length > 6) row.note("载荷 " + SyncReport.hex(frame, 6, frame.length));
            }
            if (code != action && !(action == 39 && code == 62)) continue;
            try {
                List<Sample> decoded = SerialHistory.decode(frame, anchor);
                int kept = 0;
                for (Sample s : decoded) {
                    if (keep == null || keep.test(s)) {
                        sink.accept(s);
                        kept++;
                    }
                }
                if (row != null) {
                    row.decoded += decoded.size();
                    row.kept += kept;
                    int dropped = decoded.size() - kept;
                    if (dropped > 0) {
                        droppedByPlan += dropped;
                        row.note("计划外日期丢弃 " + dropped + " 样本");
                    }
                }
            } catch (IllegalArgumentException ex) {
                // One bad record must not discard the other frames of this request.
                if (row != null) row.note("解码失败：" + ex.getMessage());
            }
            mainSeen |= code == action;
            napSeen |= code == 62;
        }
        return action == 39 && mainSeen && napSeen;
    }

    public boolean mainSeen() { return mainSeen; }

    public boolean napSeen() { return napSeen; }

    /** True once any frame of this reply arrived; a quiet window may then close the request. */
    public boolean settleReady() { return mainSeen || napSeen; }

    public int badFrames() { return decoder.badFrames(); }
}