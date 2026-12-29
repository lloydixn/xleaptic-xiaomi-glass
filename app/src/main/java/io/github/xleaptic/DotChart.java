package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import io.github.xleaptic.protocol.Sample;

/** 24h scatter chart (blood oxygen): dashed grid, nice y ticks, dots at sample minutes. v0.6: scrub. */
final class DotChart extends View implements Scrubbable {
    private final List<float[]> points = new ArrayList<>();
    private final List<ScrubData.Point> scrubPoints = new ArrayList<>();
    private final int color;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path grid = new Path();
    private final float d, sd;
    private double lo = 0, hi = 1, step = 1;
    private final boolean empty;
    private ScrubData.Point cursor;
    private String scrubLabel = "数值", scrubUnit = "";

    DotChart(Context c, List<Sample> samples, int color, String emptyText) {
        super(c);
        this.color = color;
        this.emptyText = emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (Sample s : samples) {
            float m = ChartMath.minuteOfDay(s.startMillis);
            if (m < 0 || m > 1440) continue;
            points.add(new float[]{m, (float) s.value});
            min = Math.min(min, s.value); max = Math.max(max, s.value);
        }
        points.sort((a, b) -> Float.compare(a[0], b[0]));
        empty = points.isEmpty();
        if (!empty) {
            // keep a sensible span so a flat line of readings still reads as "high in range"
            min = Math.min(min, 90); max = Math.max(max, 100);
            double[] ax = ChartMath.axis(min, max, 3);
            lo = ax[0]; hi = ax[1]; step = ax[2];
        }
        setContentDescription(empty ? emptyText : "24 小时散点图，共 " + points.size() + " 条记录");
        ScrubHelper.install(this);
    }

    DotChart scrub(String label, String unit) {
        scrubLabel = label == null ? "数值" : label;
        scrubUnit = unit == null ? "" : unit;
        scrubPoints.clear();
        for (float[] p : points) {
            String n = ChartMath.fmt(p[1]);
            scrubPoints.add(new ScrubData.Point(p[0], p[1], scrubUnit.isEmpty() ? n : n + " " + scrubUnit, null));
        }
        return this;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (empty || w <= 0 || h <= 0) { ChartMath.drawEmpty(canvas, paint, this, emptyText); return; }
        float leftPad = 34 * d, right = 8 * d, top = 6 * d, bottomPad = 20 * d;
        float plotW = w - leftPad - right, plotH = h - top - bottomPad;
        grid.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9.5f * sd);
        for (double v = lo; v <= hi + step * 0.01; v += step) {
            float y = top + plotH * (float) (1 - (v - lo) / (hi - lo));
            grid.moveTo(leftPad, y); grid.lineTo(w - right, y);
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(ChartMath.fmt(v), leftPad - 4 * d, y + 3.2f * d, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        paint.setColor(Ui.LINE);
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        canvas.drawPath(grid, paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        for (int i = 0; i < ChartMath.X_LABELS.length; i++) {
            float x = leftPad + plotW * i / 4f;
            paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            canvas.drawText(ChartMath.X_LABELS[i], x, h - 4 * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
        float r = 2.8f * d;
        paint.setColor(MonetPalette.alpha(color, 0.22f));
        for (float[] p : points) {
            float x = leftPad + p[0] / 1440f * plotW;
            float y = top + plotH * (float) (1 - (p[1] - lo) / (hi - lo));
            canvas.drawCircle(x, y, r * 1.9f, paint);
        }
        paint.setColor(color);
        for (float[] p : points) {
            float x = leftPad + p[0] / 1440f * plotW;
            float y = top + plotH * (float) (1 - (p[1] - lo) / (hi - lo));
            canvas.drawCircle(x, y, r, paint);
        }
        if (cursor != null) {
            float x = leftPad + cursor.minute / 1440f * plotW;
            float y = top + plotH * (float) (1 - (cursor.value - lo) / (hi - lo));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, d));
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.75f));
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(x, top, x, top + plotH, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, y, 5.6f * d, paint);
            paint.setColor(color);
            canvas.drawCircle(x, y, 3.8f * d, paint);
        }
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return empty ? null : ScrubData.nearest(scrubPoints, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return 34 * d; }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - 34 * d - 8 * d); }

    @Override public float scrubPlotTop() { return 14 * d; }

    @Override public String scrubLabel() { return scrubLabel; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return color; }
}