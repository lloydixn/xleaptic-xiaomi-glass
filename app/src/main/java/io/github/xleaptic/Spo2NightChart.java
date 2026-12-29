package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 血氧夜间散点 / 阶梯线（v0.7）：95–100% 安全区背景带 + 90–95% 临界带；低于 90% 的点用红色警示环标记；
 * 支持按压拖动查看数值。
 */
final class Spo2NightChart extends View implements Scrubbable {
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M/d", Locale.ROOT);

    static final class Pt {
        final float x;
        final double value;
        final String detail;

        Pt(float x, double value, String detail) { this.x = x; this.value = value; this.detail = detail; }
    }

    private final List<Pt> pts = new ArrayList<>();
    private final List<ScrubData.Point> points = new ArrayList<>();
    private final boolean period;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path(), grid = new Path();
    private final float d, sd;
    private double lo = 82, hi = 100;
    private boolean empty = true;
    private ScrubData.Point cursor;

    private Spo2NightChart(Context c, boolean period, String emptyText) {
        super(c);
        this.period = period;
        this.emptyText = emptyText == null ? "暂无血氧记录" : emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    static Spo2NightChart day(Context c, List<Sample> samples) {
        Spo2NightChart v = new Spo2NightChart(c, false, "当日暂无血氧记录");
        if (samples != null) {
            for (Sample s : samples) {
                float m = ChartMath.minuteOfDay(s.startMillis);
                if (m < 0 || m > 1440) continue;
                v.pts.add(new Pt(m, s.value,
                        HM.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()))
                                + " · " + Math.round(s.value) + "%"
                                + (s.value < 90 ? " · 低于 90% 警戒" : s.value < 95 ? " · 临界" : " · 安全区")));
            }
        }
        v.pts.sort((a, b) -> Float.compare(a.x, b.x));
        v.finish();
        return v;
    }

    static Spo2NightChart period(Context c, List<DayLog> recentDays, int count) {
        Spo2NightChart v = new Spo2NightChart(c, true, "近周期暂无血氧记录");
        if (recentDays != null) {
            int limit = Math.min(recentDays.size(), Math.max(1, count));
            List<DayLog> ordered = new ArrayList<>();
            for (int i = limit - 1; i >= 0; i--) {
                DayLog d = recentDays.get(i);
                if (d != null && d.mean(Sample.SPO2) != null) ordered.add(d);
            }
            int n = ordered.size();
            for (int i = 0; i < n; i++) {
                DayLog day = ordered.get(i);
                double mean = day.mean(Sample.SPO2);
                double min = Double.MAX_VALUE;
                for (Sample s : day.get(Sample.SPO2)) min = Math.min(min, s.value);
                float x = n <= 1 ? 720f : i * 1440f / (n - 1);
                v.pts.add(new Pt(x, mean,
                        MD.format(day.date) + " · 均值 " + String.format(Locale.ROOT, "%.1f%%", mean)
                                + " · 最低 " + Math.round(min) + "%"
                                + (min < 90 ? " · 低于 90% 警戒" : "")));
            }
        }
        v.finish();
        return v;
    }

    private void finish() {
        empty = pts.isEmpty();
        if (empty) return;
        double min = 100;
        for (Pt p : pts) min = Math.min(min, p.value);
        lo = Math.min(82, Math.floor(min) - 2);
        lo = Math.min(lo, 84);
        for (Pt p : pts) {
            points.add(new ScrubData.Point(p.x, p.value, Math.round(p.value) + "%", p.detail));
        }
        points.sort((a, b) -> Float.compare(a.minute, b.minute));
        setContentDescription(empty ? emptyText : "夜间血氧图，可左右拖动查看数值");
    }

    private float plotLeft() { return 28 * d; }
    private float plotRight() { return 8 * d; }
    private float plotTop() { return 6 * d; }
    private float plotBottom() { return 20 * d; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (empty) { ChartMath.drawEmpty(canvas, paint, this, emptyText); return; }
        float left = plotLeft(), right = plotRight(), top = plotTop(), bottom = plotBottom();
        float plotW = w - left - right, plotH = h - top - bottom;
        if (plotW <= 0 || plotH <= 0) return;

        // safety bands
        float y95 = y(95, top, plotH), y90 = y(90, top, plotH);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MonetPalette.alpha(HealthTokens.spo2(), Ui.DARK ? 0.16f : 0.11f));
        canvas.drawRect(left, y(100, top, plotH), left + plotW, y95, paint);
        paint.setColor(MonetPalette.alpha(Ui.WARNING, Ui.DARK ? 0.12f : 0.08f));
        canvas.drawRect(left, y95, left + plotW, y90, paint);
        paint.setColor(MonetPalette.alpha(Ui.DANGER, Ui.DARK ? 0.10f : 0.06f));
        canvas.drawRect(left, y90, left + plotW, top + plotH, paint);

        // grid + y labels
        grid.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9.5f * sd);
        int[] ticks = {85, 90, 95, 100};
        for (int t : ticks) {
            if (t < lo) continue;
            float gy = y(t, top, plotH);
            grid.moveTo(left, gy); grid.lineTo(left + plotW, gy);
            paint.setColor(t == 90 ? Ui.DANGER : Ui.TEXT3);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(t + "%", left - 4 * d, gy + 3.2f * d, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        paint.setColor(Ui.LINE);
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        canvas.drawPath(grid, paint);
        paint.setPathEffect(null);

        // step line
        line.reset();
        for (int i = 0; i < pts.size(); i++) {
            float x = left + pts.get(i).x / 1440f * plotW;
            float yv = y(pts.get(i).value, top, plotH);
            if (i == 0) line.moveTo(x, yv);
            else {
                float prevY = y(pts.get(i - 1).value, top, plotH);
                line.lineTo(x, prevY);
                line.lineTo(x, yv);
            }
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(MonetPalette.alpha(HealthTokens.spo2(), 0.70f));
        paint.setStrokeWidth(1.6f * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(line, paint);

        // scatter points; <90 red ring, <95 warning
        for (Pt p : pts) {
            float x = left + p.x / 1440f * plotW;
            float yv = y(p.value, top, plotH);
            if (p.value < 90) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2 * d);
                paint.setColor(Ui.DANGER);
                canvas.drawCircle(x, yv, 5.4f * d, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Ui.DANGER);
                canvas.drawCircle(x, yv, 3.4f * d, paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(p.value < 95 ? Ui.WARNING : HealthTokens.spo2());
                canvas.drawCircle(x, yv, 3.0f * d, paint);
            }
        }

        // x labels
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        paint.setTextSize(9.5f * sd);
        if (!period) {
            for (int i = 0; i < 5; i++) {
                float x = left + plotW * i / 4f;
                paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
                canvas.drawText(ChartMath.X_LABELS[i], x, h - 4 * d, paint);
            }
        } else {
            paint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(dateOf(pts.get(0).detail), left, h - 4 * d, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(dateOf(pts.get(pts.size() - 1).detail), left + plotW, h - 4 * d, paint);
        }

        if (cursor != null) {
            float x = left + cursor.minute / 1440f * plotW;
            float cy = y(cursor.value, top, plotH);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, d));
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.75f));
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(x, top, x, top + plotH, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, cy, 5.4f * d, paint);
            paint.setColor(cursor.value < 90 ? Ui.DANGER : cursor.value < 95 ? Ui.WARNING : HealthTokens.spo2());
            canvas.drawCircle(x, cy, 3.6f * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private static String dateOf(String detail) {
        int sp = detail == null ? -1 : detail.indexOf(' ');
        return sp > 0 ? detail.substring(0, sp) : "";
    }

    private float y(double v, float top, float plotH) {
        return top + plotH * (float) (1 - (v - lo) / (hi - lo));
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return points.isEmpty() ? null : ScrubData.nearest(points, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return plotLeft(); }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - plotLeft() - plotRight()); }

    @Override public float scrubPlotTop() { return 10 * d; }

    @Override public String scrubLabel() { return "血氧"; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return HealthTokens.spo2(); }
}