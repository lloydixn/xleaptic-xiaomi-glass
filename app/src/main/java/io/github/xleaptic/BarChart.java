package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 24h bar chart (stress / hourly steps). Bins are spread evenly over 00:00→24:00;
 * NaN or ≤0 bins draw nothing. v0.6: scrub cursor + nearest bin bubble.
 */
final class BarChart extends View implements Scrubbable {
    private final float[] bins;
    private final int color;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path grid = new Path();
    private final float d, sd;
    private double hi = 1, step = 1;
    private boolean empty = true;
    private final List<ScrubData.Point> scrubPoints = new ArrayList<>();
    private ScrubData.Point cursor;
    private String scrubLabel = "数值", scrubUnit = "";

    BarChart(Context c, float[] bins, int color, double suggestedMax, String emptyText) {
        super(c);
        this.bins = bins == null ? new float[0] : bins;
        this.color = color;
        this.emptyText = emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        double max = 0;
        for (float v : this.bins) if (!Float.isNaN(v) && v > max) max = v;
        if (max > 0 && this.bins.length > 0) {
            empty = false;
            max = Math.max(max, suggestedMax);
            double[] ax = ChartMath.axis(0, max, 3);
            hi = ax[1]; step = ax[2];
        }
        setContentDescription(empty ? emptyText : "24 小时柱状图");
        ScrubHelper.install(this);
    }

    BarChart scrub(String label, String unit) {
        scrubLabel = label == null ? "数值" : label;
        scrubUnit = unit == null ? "" : unit;
        scrubPoints.clear();
        if (!empty) {
            int n = bins.length;
            for (int i = 0; i < n; i++) {
                if (Float.isNaN(bins[i]) || bins[i] <= 0) continue;
                float minute = (i + 0.5f) * 1440f / n;
                String num = ChartMath.fmt(bins[i]);
                scrubPoints.add(new ScrubData.Point(minute, bins[i], scrubUnit.isEmpty() ? num : num + " " + scrubUnit, null));
            }
        }
        return this;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (empty || w <= 0 || h <= 0) { ChartMath.drawEmpty(canvas, paint, this, emptyText); return; }
        float leftPad = 30 * d, right = 8 * d, top = 6 * d, bottomPad = 20 * d;
        float plotW = w - leftPad - right, plotH = h - top - bottomPad;
        grid.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9.5f * sd);
        for (double v = 0; v <= hi + step * 0.01; v += step) {
            float y = top + plotH * (float) (1 - v / hi);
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

        int n = bins.length;
        float slot = plotW / n;
        float barW = Math.max(2 * d, Math.min(10 * d, slot * 0.56f));
        for (int i = 0; i < n; i++) {
            float v = bins[i];
            if (Float.isNaN(v) || v <= 0) continue;
            float cx = leftPad + slot * (i + 0.5f);
            float topY = top + plotH * (float) (1 - Math.min(1, v / hi));
            float bottomY = top + plotH;
            paint.setColor(color);
            canvas.drawRoundRect(cx - barW / 2f, topY, cx + barW / 2f, bottomY, Math.min(3 * d, barW / 2f), Math.min(3 * d, barW / 2f), paint);
        }
        if (cursor != null) {
            float x = leftPad + cursor.minute / 1440f * plotW;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, d));
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.75f));
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(x, top, x, top + plotH, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            float topY = top + plotH * (float) (1 - Math.min(1, cursor.value / hi));
            paint.setColor(MonetPalette.alpha(color, 0.30f));
            canvas.drawRoundRect(x - barW * 0.9f, topY - 2 * d, x + barW * 0.9f, top + plotH, 4 * d, 4 * d, paint);
            paint.setColor(color);
            canvas.drawRoundRect(x - barW * 0.65f, topY, x + barW * 0.65f, top + plotH, 3 * d, 3 * d, paint);
        }
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return empty ? null : ScrubData.nearest(scrubPoints, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return 30 * d; }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - 30 * d - 8 * d); }

    @Override public float scrubPlotTop() { return 14 * d; }

    @Override public String scrubLabel() { return scrubLabel; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return color; }
}