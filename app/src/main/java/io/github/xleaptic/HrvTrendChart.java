package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * HRV 主图（v0.7）：夜间折线 + 7 日均值虚线 + 基线偏离色带（基线 ±10% 为翡翠绿安全带，
 * 带外为琥珀偏离带）；支持按压拖动看数值与时间。
 */
final class HrvTrendChart extends View implements Scrubbable {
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
    private final double baseline, sevenDay;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path(), grid = new Path();
    private final float d, sd;
    private double lo = 0, hi = 100, step = 20;
    private boolean empty = true;
    private ScrubData.Point cursor;

    private HrvTrendChart(Context c, boolean period, double baseline, double sevenDay, String emptyText) {
        super(c);
        this.period = period;
        this.baseline = baseline;
        this.sevenDay = sevenDay;
        this.emptyText = emptyText == null ? "暂无 HRV 记录" : emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    static HrvTrendChart day(Context c, List<Sample> samples, double baseline, double sevenDay) {
        HrvTrendChart v = new HrvTrendChart(c, false, baseline, sevenDay, "当日暂无 HRV 记录");
        if (samples != null) {
            for (Sample s : samples) {
                float m = ChartMath.minuteOfDay(s.startMillis);
                if (m < 0 || m > 1440) continue;
                if (s.value <= 0) continue;
                String detail = HM.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()))
                        + " · HRV " + HealthMetrics.number(s.value) + " ms";
                v.pts.add(new Pt(m, s.value, detail));
            }
        }
        v.pts.sort((a, b) -> Float.compare(a.x, b.x));
        v.finish();
        return v;
    }

    static HrvTrendChart period(Context c, List<DayLog> recentDays, int count, double baseline, double sevenDay) {
        HrvTrendChart v = new HrvTrendChart(c, true, baseline, sevenDay, "近周期暂无 HRV 记录");
        if (recentDays != null) {
            int limit = Math.min(recentDays.size(), Math.max(1, count));
            List<DayLog> ordered = new ArrayList<>();
            for (int i = limit - 1; i >= 0; i--) {
                DayLog d = recentDays.get(i);
                if (d != null && d.mean(Sample.HRV) != null && d.mean(Sample.HRV) > 0) ordered.add(d);
            }
            int n = ordered.size();
            for (int i = 0; i < n; i++) {
                DayLog day = ordered.get(i);
                double val = day.mean(Sample.HRV);
                float x = n <= 1 ? 720f : i * 1440f / (n - 1);
                v.pts.add(new Pt(x, val, MD.format(day.date) + " · HRV " + HealthMetrics.number(val) + " ms"));
            }
        }
        v.finish();
        return v;
    }

    private void finish() {
        empty = pts.isEmpty();
        if (empty) return;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (Pt p : pts) { min = Math.min(min, p.value); max = Math.max(max, p.value); }
        if (baseline > 0) { min = Math.min(min, baseline * 0.85); max = Math.max(max, baseline * 1.15); }
        if (sevenDay > 0) { min = Math.min(min, sevenDay); max = Math.max(max, sevenDay); }
        double[] ax = ChartMath.axis(min - 2, max + 2, 4);
        lo = ax[0]; hi = ax[1]; step = ax[2];
        for (Pt p : pts) points.add(new ScrubData.Point(p.x, p.value, HealthMetrics.number(p.value) + " ms", p.detail));
        points.sort((a, b) -> Float.compare(a.minute, b.minute));
        setContentDescription(empty ? emptyText : "HRV 趋势图，可左右拖动查看数值");
    }

    private float plotLeft() { return 30 * d; }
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

        int hrvColor = HealthTokens.hrv();
        if (baseline > 0) {
            double bandLo = baseline * 0.90, bandHi = baseline * 1.10;
            // outer deviation band (amber) baseline ±20%
            float yOuterHi = y(baseline * 1.20, top, plotH), yOuterLo = y(baseline * 0.80, top, plotH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(MonetPalette.alpha(Ui.WARNING, Ui.DARK ? 0.10f : 0.08f));
            canvas.drawRect(left, yOuterHi, left + plotW, yOuterLo, paint);
            // inner normal band (emerald)
            float yBandHi = y(bandHi, top, plotH), yBandLo = y(bandLo, top, plotH);
            paint.setColor(MonetPalette.alpha(hrvColor, Ui.DARK ? 0.16f : 0.12f));
            canvas.drawRect(left, yBandHi, left + plotW, yBandLo, paint);
            // baseline line
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f * d);
            paint.setColor(MonetPalette.alpha(hrvColor, 0.75f));
            paint.setPathEffect(new DashPathEffect(new float[]{4 * d, 3 * d}, 0));
            float yb = y(baseline, top, plotH);
            canvas.drawLine(left, yb, left + plotW, yb, paint);
            paint.setPathEffect(null);
        }

        // grid + labels
        grid.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9.5f * sd);
        for (double v = lo; v <= hi + step * 0.01; v += step) {
            float gy = y(v, top, plotH);
            grid.moveTo(left, gy); grid.lineTo(left + plotW, gy);
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(ChartMath.fmt(v), left - 4 * d, gy + 3.2f * d, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        paint.setColor(Ui.LINE);
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        canvas.drawPath(grid, paint);
        paint.setPathEffect(null);

        // 7-day mean line
        if (sevenDay > 0 && sevenDay >= lo && sevenDay <= hi) {
            float ym = y(sevenDay, top, plotH);
            paint.setColor(Ui.INFO);
            paint.setStrokeWidth(1.4f * d);
            paint.setPathEffect(new DashPathEffect(new float[]{6 * d, 3 * d}, 0));
            canvas.drawLine(left, ym, left + plotW, ym, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(8.5f * sd);
            paint.setTextAlign(Paint.Align.RIGHT);
            paint.setColor(Ui.INFO);
            canvas.drawText("7日均值 " + HealthMetrics.number(sevenDay), left + plotW - 2 * d, ym - 3.5f * d, paint);
        }

        // line + points
        line.reset();
        for (int i = 0; i < pts.size(); i++) {
            float x = left + pts.get(i).x / 1440f * plotW;
            float yv = y(pts.get(i).value, top, plotH);
            if (i == 0) line.moveTo(x, yv); else line.lineTo(x, yv);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(hrvColor);
        paint.setStrokeWidth(1.9f * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(line, paint);
        paint.setStyle(Paint.Style.FILL);
        for (Pt p : pts) {
            float x = left + p.x / 1440f * plotW;
            float yv = y(p.value, top, plotH);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, yv, 3.8f * d, paint);
            paint.setColor(hrvColor);
            canvas.drawCircle(x, yv, 2.6f * d, paint);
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
            List<Pt> sorted = new ArrayList<>(pts);
            sorted.sort((a, b) -> Float.compare(a.x, b.x));
            paint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(dateOf(sorted.get(0).detail), left, h - 4 * d, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(dateOf(sorted.get(sorted.size() - 1).detail), left + plotW, h - 4 * d, paint);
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
            paint.setColor(hrvColor);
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

    @Override public String scrubLabel() { return "HRV"; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return HealthTokens.hrv(); }
}