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
 * 压力 24h 分段色块柱状图（v0.7）：小时均值按 青→蓝→橙→红 四档着色；周/月视图为每天均值色块；
 * 支持按压拖动查看数值与状态。
 */
final class PressureBlockChart extends View implements Scrubbable {
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M/d", Locale.ROOT);

    static final class Bin {
        final float x;
        final double value;
        final String detail;

        Bin(float x, double value, String detail) { this.x = x; this.value = value; this.detail = detail; }
    }

    private final List<Bin> bins = new ArrayList<>();
    private final List<ScrubData.Point> points = new ArrayList<>();
    private final boolean period;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path grid = new Path();
    private final float d, sd;
    private boolean empty = true;
    private ScrubData.Point cursor;

    private PressureBlockChart(Context c, boolean period, String emptyText) {
        super(c);
        this.period = period;
        this.emptyText = emptyText == null ? "暂无压力记录" : emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    static PressureBlockChart day(Context c, List<Sample> samples) {
        PressureBlockChart v = new PressureBlockChart(c, false, "当日暂无压力记录");
        float[] hourly = HealthPage.hourlyAverage(samples == null ? new ArrayList<>() : samples);
        for (int h = 0; h < 24; h++) {
            if (Float.isNaN(hourly[h]) || hourly[h] <= 0) continue;
            String tier = tierLabel(hourly[h]);
            v.bins.add(new Bin(h * 60f + 30f, hourly[h],
                    String.format(Locale.ROOT, "%02d:00–%02d:00 · 均值 %d 分 · %s", h, (h + 1) % 24,
                            Math.round(hourly[h]), tier)));
        }
        v.finish();
        return v;
    }

    static PressureBlockChart period(Context c, List<DayLog> recentDays, int count) {
        PressureBlockChart v = new PressureBlockChart(c, true, "近周期暂无压力记录");
        if (recentDays != null) {
            int limit = Math.min(recentDays.size(), Math.max(1, count));
            List<DayLog> ordered = new ArrayList<>();
            for (int i = limit - 1; i >= 0; i--) {
                DayLog d = recentDays.get(i);
                if (d != null && d.mean(Sample.PRESSURE) != null) ordered.add(d);
            }
            int n = ordered.size();
            for (int i = 0; i < n; i++) {
                DayLog day = ordered.get(i);
                double val = day.mean(Sample.PRESSURE);
                float x = n <= 1 ? 720f : i * 1440f / (n - 1);
                String label = MD.format(day.date);
                v.bins.add(new Bin(x, val,
                        label + " · 均值 " + Math.round(val) + " 分 · " + tierLabel(val)));
            }
        }
        v.finish();
        return v;
    }

    private static String tierLabel(double v) {
        if (v < 30) return "放松";
        if (v < 55) return "正常";
        if (v < 75) return "偏高";
        return "高压力";
    }

    private void finish() {
        empty = bins.isEmpty();
        if (empty) return;
        bins.sort((a, b) -> Float.compare(a.x, b.x));
        for (Bin b : bins) points.add(new ScrubData.Point(b.x, b.value, Math.round(b.value) + " 分", b.detail));
        setContentDescription(empty ? emptyText : "压力分段色块柱状图，可左右拖动查看数值");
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

        grid.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9.5f * sd);
        for (int v = 0; v <= 100; v += 50) {
            float gy = top + plotH * (1 - v / 100f);
            grid.moveTo(left, gy); grid.lineTo(left + plotW, gy);
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(String.valueOf(v), left - 4 * d, gy + 3.2f * d, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        paint.setColor(Ui.LINE);
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        canvas.drawPath(grid, paint);
        paint.setPathEffect(null);

        float slot = period ? plotW / Math.max(1, bins.size()) : plotW / 24f;
        float barW = Math.max(3 * d, Math.min(14 * d, slot * (period ? 0.42f : 0.62f)));
        paint.setStyle(Paint.Style.FILL);
        for (Bin b : bins) {
            float x = left + b.x / 1440f * plotW;
            float bh = Math.max(2 * d, (float) Math.min(100, b.value) / 100f * plotH);
            paint.setColor(HealthTokens.pressureTierColor(b.value));
            canvas.drawRoundRect(x - barW / 2f, top + plotH - bh, x + barW / 2f, top + plotH,
                    Math.min(3 * d, barW / 2f), Math.min(3 * d, barW / 2f), paint);
        }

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
            canvas.drawText(detailDate(bins.get(0)), left, h - 4 * d, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(detailDate(bins.get(bins.size() - 1)), left + plotW, h - 4 * d, paint);
        }

        if (cursor != null) {
            float x = left + cursor.minute / 1440f * plotW;
            float cy = top + plotH * (float) (1 - Math.min(100, cursor.value) / 100f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, d));
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.75f));
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(x, top, x, top + plotH, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, cy, 5 * d, paint);
            paint.setColor(HealthTokens.pressureTierColor(cursor.value));
            canvas.drawCircle(x, cy, 3.2f * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private static String detailDate(Bin b) {
        int sp = b.detail.indexOf(' ');
        return sp > 0 ? b.detail.substring(0, sp) : "";
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return points.isEmpty() ? null : ScrubData.nearest(points, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return plotLeft(); }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - plotLeft() - plotRight()); }

    @Override public float scrubPlotTop() { return 10 * d; }

    @Override public String scrubLabel() { return "压力"; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return HealthTokens.pressure(); }
}