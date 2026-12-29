package io.github.xleaptic.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-batch sync diagnostics (v0.6.1): one row per sync request, recording how many raw frames the
 * ring answered with, how many samples were decoded and how many were kept for saving. Pure Java so
 * the counters and the text format stay unit-testable without a Bluetooth link.
 */
public final class SyncReport {
    /** One request: label + channel + counters + status/notes. */
    public static final class Row {
        public final String label;
        public final String channel;
        public int frames;
        public int decoded;
        public int kept;
        /** True for one-shot commands that may finish without a counted reply frame (clock, total steps, battery). */
        public boolean ackOptional;
        public String status = "";
        private final StringBuilder notes = new StringBuilder();
        private final StringBuilder codes = new StringBuilder();

        Row(String label, String channel) {
            this.label = label;
            this.channel = channel == null ? "" : channel;
        }

        /** Records one received frame kind (e.g. 39 / 62) so firmware frame coverage stays visible. */
        public void sawCode(int code) {
            if (codes.length() > 0) codes.append(',');
            codes.append(code);
        }

        public void note(String text) {
            if (text == null || text.isEmpty()) return;
            if (notes.length() > 0) notes.append("；");
            notes.append(text);
        }

        public String noteText() { return notes.toString(); }

        public void fail(String why) {
            status = why == null || why.isEmpty() ? "失败" : "失败：" + why;
        }

        public void ok() {
            if ("command".equals(channel) && ackOptional && frames == 0) {
                status = "成功·命令无需计数";
            } else {
                status = (frames == 0 && !"command".equals(channel)) ? "无应答帧" : (decoded == 0 && !"command".equals(channel) ? "成功·无样本" : "成功");
            }
        }

        String line() {
            StringBuilder b = new StringBuilder();
            b.append(label).append(" [").append(channel).append("]");
            b.append(" ｜ 收帧 ").append(frames).append(" · 解码 ").append(decoded).append(" · 入库 ").append(kept);
            if (!status.isEmpty()) b.append(" ｜ ").append(status);
            if (codes.length() > 0) b.append(" ｜ 帧类型 ").append(codes);
            if (notes.length() > 0) b.append(" ｜ ").append(notes);
            return b.toString();
        }
    }

    private final long startedAt;
    private long finishedAt;
    private boolean complete;
    private String detail = "";
    private final List<Row> rows = new ArrayList<>();

    public SyncReport(long startedAt) {
        this.startedAt = startedAt;
    }

    public Row add(String label, String channel) {
        Row row = new Row(label, channel);
        rows.add(row);
        return row;
    }

    public List<Row> rows() { return rows; }

    public void finish(boolean complete, String detail) {
        this.finishedAt = System.currentTimeMillis();
        this.complete = complete;
        this.detail = detail == null ? "" : detail;
    }

    public boolean complete() { return complete; }

    public String detail() { return detail; }

    /** First bytes of a payload as hex, used to diagnose firmware layouts without a debugger. */
    public static String hex(byte[] data, int from, int max) {
        if (data == null) return "";
        int end = Math.min(data.length, from + Math.max(0, max));
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, from); i < end; i++) {
            if (b.length() > 0) b.append(' ');
            b.append(String.format(java.util.Locale.ROOT, "%02x", data[i] & 255));
        }
        return b.toString();
    }

    /** Multi-line text shown by 「我的 · 同步诊断」 and persisted for later inspection. */
    public String format() {
        StringBuilder b = new StringBuilder();
        b.append("上次同步：").append(stamp(finishedAt > 0 ? finishedAt : startedAt))
                .append(" · ").append(complete ? "完成" : "未完成");
        if (!detail.isEmpty()) b.append(" · ").append(detail);
        for (Row row : rows) b.append('\n').append(row.line());
        return b.toString();
    }

    private static String stamp(long at) {
        java.time.ZonedDateTime t = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault());
        return String.format(java.util.Locale.ROOT, "%02d-%02d %02d:%02d",
                t.getMonthValue(), t.getDayOfMonth(), t.getHour(), t.getMinute());
    }
}