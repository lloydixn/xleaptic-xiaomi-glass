package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import io.github.xleaptic.protocol.ManualMeasureProtocol;

/** T17/T18/T21：手动测量原始帧、逐项结果与失败记录（logcat + SharedPreferences，不做 DB 迁移）。 */
final class ManualMeasureLog {
    private static final String PREFS = "manual_measure_log";
    private static final String KEY_ENTRIES = "entries";
    private static final int MAX_ENTRIES = 100;

    private ManualMeasureLog() {}

    /** T18/T21：记录每一帧原始 0x69 应答（含被忽略的 0 值进度/确认帧与静默窗口内的每一帧）。 */
    static void frame(Context context, int expectedType, byte[] frame) {
        if (frame == null) return;
        int type = frame.length > 1 ? frame[1] & 255 : -1;
        int status = frame.length > 2 ? frame[2] & 255 : -1;
        StringBuilder line = new StringBuilder();
        line.append(System.currentTimeMillis())
                .append(" expectType=").append(expectedType)
                .append(" type=").append(type)
                .append(" status=").append(status)
                .append(" outcome=RX");
        if (frame.length > 3) line.append(" p2=").append(frame[3] & 255);
        if (frame.length > 4) line.append(" p3=").append(frame[4] & 255);
        if (frame.length > 5) line.append(" p4=").append(frame[5] & 255);
        if (frame.length > 8) line.append(" p7=").append(frame[8] & 255);
        line.append(" frame=").append(ManualMeasureProtocol.hex(frame));
        append(context, line.toString());
    }

    static void success(Context context, int type, ManualMeasureProtocol.Reply reply, byte[] frame) {
        boolean hasTempField = type == ManualMeasureProtocol.TYPE_TEMPERATURE
                || type == ManualMeasureProtocol.TYPE_ONE_CLICK;
        Integer rawTemperature = hasTempField && reply != null ? reply.rawTemperature : null;
        StringBuilder fields = new StringBuilder();
        if (rawTemperature != null && rawTemperature > 0) fields.append(" rawTemperature=").append(rawTemperature);
        // T21：逐项独立——OK 只代表至少一项有效；okMetrics 列出本次有效项，
        // 一键里 0 值/体温异常项不在 okMetrics 中（对应 UI 项判失败），原始 raw 与帧仍完整保留。
        String okMetrics = reply == null ? "" : reply.validKeys();
        if (!okMetrics.isEmpty()) fields.append(" okMetrics=").append(okMetrics);
        if (reply != null && reply.temperatureAbnormal) fields.append(" note=temperature-out-of-range");
        record(context, type, reply == null ? 0 : reply.status, "OK", fields.toString(), frame);
    }

    static void failure(Context context, int type, int status, String error, byte[] frame) {
        failure(context, type, status, error, frame, null);
    }

    static void failure(Context context, int type, int status, String error, byte[] frame,
                        Integer rawTemperature) {
        StringBuilder fields = new StringBuilder();
        if (rawTemperature != null && rawTemperature > 0) fields.append(" rawTemperature=").append(rawTemperature);
        if (error != null && !error.isEmpty()) fields.append(" error=").append(error);
        record(context, type, status, "FAIL", fields.toString(), frame);
    }

    private static void record(Context context, int type, int status, String outcome, String fields,
                               byte[] frame) {
        StringBuilder line = new StringBuilder();
        line.append(System.currentTimeMillis())
                .append(" type=").append(type)
                .append(" status=").append(status)
                .append(" outcome=").append(outcome)
                .append(fields)
                .append(" frame=").append(ManualMeasureProtocol.hex(frame));
        append(context, line.toString());
    }

    /** 只读：返回 SharedPreferences manual_measure_log 里已保存的原文，不改写、不删除。 */
    static String entries(Context context) {
        if (context == null) return "";
        try {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String stored = prefs.getString(KEY_ENTRIES, "");
            return stored == null ? "" : stored;
        } catch (RuntimeException ignored) {
            return "";
        }
    }
    private static void append(Context context, String entry) {
        Log.i("Xleaptic", "manual-measure " + entry);
        if (context == null) return;
        try {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String old = prefs.getString(KEY_ENTRIES, "");
            String[] rows = old.isEmpty() ? new String[0] : old.split("\n");
            StringBuilder next = new StringBuilder();
            int from = Math.max(0, rows.length - (MAX_ENTRIES - 1));
            for (int i = from; i < rows.length; i++) next.append(rows[i]).append('\n');
            next.append(entry);
            prefs.edit().putString(KEY_ENTRIES, next.toString()).apply();
        } catch (RuntimeException ignored) {
            // 记录失败不影响测量结果呈现。
        }
    }

    /** 只读查看已保存的 manual_measure_log，可复制全部。不改写、不删除。 */
    static void showDialog(android.app.Activity host) {
        String stored = entries(host);
        boolean empty = stored == null || stored.isEmpty();
        String shown = empty ? "尚无手动测量日志。" : stored;
        android.widget.TextView view = new android.widget.TextView(host);
        view.setText(shown);
        view.setTextSize(12);
        view.setTextColor(Ui.TEXT);
        view.setTextIsSelectable(true);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        android.widget.ScrollView scroll = new android.widget.ScrollView(host);
        int pad = Math.round(20 * host.getResources().getDisplayMetrics().density);
        scroll.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(view);
        android.app.AlertDialog.Builder builder = Ui.dialog(host)
                .setTitle("手动测量日志")
                .setView(scroll)
                .setPositiveButton("关闭", null);
        if (!empty) {
            final String copyText = stored;
            builder.setNeutralButton("复制全部", (dialog, which) -> {
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("manual_measure_log", copyText));
                    android.widget.Toast.makeText(host, "已复制全部手动测量日志", android.widget.Toast.LENGTH_SHORT).show();
                }
            });
        }
        builder.show();
    }
}
