package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.view.View;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 睡眠阶梯分期甘特图（v0.7，支持按压拖动 scrub）：
 * 日视图 = 清醒/REM/浅睡/深睡 四行阶梯；周/月视图 = 每天一行的多晚分期甘特（按实际时钟位置排列）。
 */
final class SleepGanttChart extends View implements Scrubbable {
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M/d", Locale.ROOT);

    private final boolean period;
    private final List<Sample> segments = new ArrayList<>();
    private final List<DayLog> days = new ArrayList<>();
    private final List<ScrubData.Point> points = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d, sd;
    private long t0 = Long.MAX_VALUE, t1 = Long.MIN_VALUE;
    private float startMinute = 0f, spanMinutes = 1440f;
    private boolean empty = true;
    private ScrubData.Point cursor;

    private SleepGanttChart(Context c, boolean period) {
        super(c);
        this.period = period;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    static SleepGanttChart day(Context c, List<Sample> samples) {
        SleepGanttChart v = new SleepGanttChart(c, false);
        if (samples != null) {
            for (Sample s : samples) {
                int stage = (int) s.value;
                if (stage < 2 || stage > 5 || s.endMillis <= s.startMillis) continue;
                v.segments.add(s);
            }
        }
        v.segments.sort(Comparator.comparingLong(s -> s.startMillis));
        if (!v.segments.isEmpty()) {
            v.t0 = v.segments.get(0).startMillis;
            v.t1 = v.segments.get(v.segments.size() - 1).endMillis;
            v.empty = v.t1 <= v.t0;
            v.startMinute = ChartMath.minuteOfDay(v.t0);
            v.spanMinutes = Math.max(1f, (v.t1 - v.t0) / 60000f);
            for (Sample s : v.segments) {
                long mid = (s.startMillis + s.endMillis) / 2;
                float m = ChartMath.minuteOfDay(mid);
                String stage = MetricDetailActivity.stage(s.value);
                long min = Math.max(1, (s.endMillis - s.startMillis) / 60000);
                v.points.add(new ScrubData.Point(m, s.value, stage + " " + min + " 分钟",
                        HM.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()))
                                + "–" + HM.format(Instant.ofEpochMilli(s.endMillis).atZone(ZoneId.systemDefault()))));
            }
        }
        v.points.sort((a, b) -> Float.compare(a.minute, b.minute));
        v.setContentDescription(v.empty ? "暂无睡眠分期数据" : "睡眠阶梯分期图，可左右拖动查看阶段与时间");
        return v;
    }

    static SleepGanttChart period(Context c, List<DayLog> recentDays, int count) {
        SleepGanttChart v = new SleepGanttChart(c, true);
        if (recentDays != null) {
            int limit = Math.min(recentDays.size(), Math.max(1, count));
            for (int i = 0; i < limit; i++) {
                DayLog day = recentDays.get(i);
                if (day == null) continue;
                boolean has = false;
                for (Sample s : day.get(Sample.SLEEP)) {
                    int stage = (int) s.value;
                    if (stage >= 2 && stage <= 5 && s.endMillis > s.startMillis) { has = true; break; }
                }
                if (has) v.days.add(day);
            }
            // oldest at top, newest at bottom
            java.util.Collections.reverse(v.days);
            v.empty = v.days.isEmpty();
            for (DayLog day : v.days) {
                for (Sample s : day.get(Sample.SLEEP)) {
                    int stage = (int) s.value;
                    if (stage < 2 || stage > 5 || s.endMillis <= s.startMillis) continue;
                    float m = ChartMath.minuteOfDay((s.startMillis + s.endMillis) / 2);
                    String stageName = MetricDetailActivity.stage(s.value);
                    long min = Math.max(1, (s.endMillis - s.startMillis) / 60000);
                    v.points.add(new ScrubData.Point(m, s.value, stageName + " " + min + " 分钟",
                            MD.format(day.date) + " " + HM.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()))
                                    + "–" + HM.format(Instant.ofEpochMilli(s.endMillis).atZone(ZoneId.systemDefault()))));
                }
            }
        }
        v.points.sort((a, b) -> Float.compare(a.minute, b.minute));
        v.setContentDescription(v.empty ? "近周期暂无睡眠分期数据" : "多晚睡眠分期甘特图，可左右拖动查看阶段");
        return v;
    }

    private float plotLeft() { return period ? 34 * d : 6 * d; }
    private float plotRight() { return 6 * d; }
    private float plotTop() { return 6 * d; }
    private float plotBottom() { return 18 * d; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (empty) { ChartMath.drawEmpty(canvas, paint, this, period ? "近周期暂无睡眠分期数据" : "暂无睡眠分期数据"); return; }
        if (period) drawPeriod(canvas, w, h); else drawDay(canvas, w, h);
        if (cursor != null) drawCursor(canvas, w, h);
    }

    private void drawDay(Canvas canvas, float w, float h) {
        float left = plotLeft(), right = plotRight(), top = plotTop(), bottom = plotBottom();
        float plotW = w - left - right, plotH = h - top - bottom;
        if (plotW <= 0 || plotH <= 0) return;
        float rowH = plotH / 4f;
        float barH = Math.min(11 * d, rowH * 0.62f);
        long span = Math.max(1, t1 - t0);
        // row labels
        String[] labels = {"清醒", "REM", "浅睡", "深睡"};
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(8.5f * sd);
        paint.setColor(Ui.TEXT3);
        // place row labels at right edge left of axis? leave chart clean; legend below carries names.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.1f * d);
        paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.35f));
        float prevX = -1, prevCy = -1;
        float corner = Math.min(4 * d, barH / 2f);
        for (Sample s : segments) {
            int stage = (int) s.value;
            int row = rowOf(stage);
            float x0 = left + (s.startMillis - t0) / (float) span * plotW;
            float x1 = left + (s.endMillis - t0) / (float) span * plotW;
            float cy = top + rowH * row + rowH / 2f;
            if (prevX >= 0) {
                canvas.drawLine(prevX, prevCy, prevX, cy, paint);
                canvas.drawLine(prevX, cy, x0, cy, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(colorOf(stage));
            canvas.drawRoundRect(x0, cy - barH / 2f, Math.max(x1, x0 + 2.2f * d), cy + barH / 2f,
                    corner, corner, paint);
            prevX = Math.max(x1, x0 + 2.2f * d);
            prevCy = cy;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.1f * d);
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.35f));
        }
        // x labels start / end
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        paint.setTextSize(9 * sd);
        ZoneId zone = ZoneId.systemDefault();
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(HM.format(Instant.ofEpochMilli(t0).atZone(zone)), left, h - 4 * d, paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(HM.format(Instant.ofEpochMilli(t1).atZone(zone)), w - right, h - 4 * d, paint);
        paint.setTextAlign(Paint.Align.LEFT);
        if (labels.length == 0) return;
    }

    private void drawPeriod(Canvas canvas, float w, float h) {
        float left = plotLeft(), right = plotRight(), top = plotTop(), bottom = plotBottom();
        float plotW = w - left - right, plotH = h - top - bottom;
        if (plotW <= 0 || plotH <= 0 || days.isEmpty()) return;
        int n = days.size();
        float rowH = plotH / n;
        float barH = Math.max(2 * d, Math.min(10 * d, rowH * 0.66f));
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(Math.min(8.5f * sd, Math.max(6.5f * sd, rowH * 0.7f)));
        for (int i = 0; i < n; i++) {
            DayLog day = days.get(i);
            float cy = top + rowH * (i + 0.5f);
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(MD.format(day.date), 0, cy + 3 * d, paint);
            // baseline track
            paint.setColor(MonetPalette.alpha(Ui.LINE, 0.45f));
            canvas.drawRect(left, cy - barH * 0.12f, left + plotW, cy + barH * 0.12f, paint);
            for (Sample s : day.get(Sample.SLEEP)) {
                int stage = (int) s.value;
                if (stage < 2 || stage > 5 || s.endMillis <= s.startMillis) continue;
                paint.setColor(colorOf(stage));
                float a = ChartMath.minuteOfDay(s.startMillis), b = ChartMath.minuteOfDay(s.endMillis);
                if (b >= a) {
                    canvas.drawRect(left + a / 1440f * plotW, cy - barH / 2f,
                            left + Math.max(b, a + 3) / 1440f * plotW, cy + barH / 2f, paint);
                } else {
                    canvas.drawRect(left + a / 1440f * plotW, cy - barH / 2f, left + plotW, cy + barH / 2f, paint);
                    canvas.drawRect(left, cy - barH / 2f, left + b / 1440f * plotW, cy + barH / 2f, paint);
                }
            }
        }
        // 24h guides
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d * 0.6f));
        paint.setColor(MonetPalette.alpha(Ui.LINE, 0.65f));
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        for (int i = 0; i < 5; i++) {
            float x = left + plotW * i / 4f;
            canvas.drawLine(x, top, x, top + plotH, paint);
        }
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        paint.setTextSize(9 * sd);
        for (int i = 0; i < 5; i++) {
            float x = left + plotW * i / 4f;
            paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            canvas.drawText(ChartMath.X_LABELS[i], x, h - 3 * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawCursor(Canvas canvas, float w, float h) {
        float left = plotLeft(), plotW = w - left - plotRight();
        if (plotW <= 0) return;
        float x = xOfMinute(cursor.minute);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d));
        paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.8f));
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        canvas.drawLine(x, plotTop(), x, h - plotBottom(), paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorOf((int) cursor.value));
        canvas.drawCircle(x, plotTop() + 5 * d, 3.6f * d, paint);
    }

    /** 日视图横轴按实际睡眠跨度归一；周/月视图为一天 0–24h。 */
    private float xOfMinute(float minute) {
        float left = plotLeft(), plotW = Math.max(0, getWidth() - left - plotRight());
        if (period) return left + minute / 1440f * plotW;
        float elapsed = (minute - startMinute + 1440f) % 1440f;
        elapsed = Math.max(0f, Math.min(spanMinutes, elapsed));
        return left + elapsed / Math.max(1f, spanMinutes) * plotW;
    }

    private static int rowOf(int stage) {
        if (stage == 5) return 0;
        if (stage == 4) return 1;
        if (stage == 2) return 2;
        return 3;
    }

    private static int colorOf(int stage) {
        if (stage == 5) return HealthTokens.sleepAwake();
        if (stage == 4) return HealthTokens.sleepRem();
        if (stage == 2) return HealthTokens.sleepLight();
        return HealthTokens.sleepDeep();
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        if (points.isEmpty()) return null;
        if (!period) {
            float actual = (startMinute + minute / 1440f * spanMinutes) % 1440f;
            return ScrubData.nearest(points, actual);
        }
        return ScrubData.nearest(points, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return plotLeft(); }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - plotLeft() - plotRight()); }

    @Override public float scrubPlotTop() { return 10 * d; }

    @Override public String scrubLabel() { return "睡眠阶段"; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return cursor == null ? HealthTokens.sleep() : colorOf((int) cursor.value); }
}