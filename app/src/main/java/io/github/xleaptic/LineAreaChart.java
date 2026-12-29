package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import io.github.xleaptic.protocol.Sample;

/**
 * 24h line chart with gradient area (heart rate / HRV / temperature). Dashed grid, nice y ticks,
 * 00:00→24:00 x axis, gap-aware line segments, graceful empty state.
 * v0.6: scrub — 按住横向拖动吸附最近点并画游标（{@link ScrubHelper}）。
 */
final class LineAreaChart extends View implements Scrubbable {
    private final List<float[]> points = new ArrayList<>();
    private final List<ScrubData.Point> scrubPoints = new ArrayList<>();
    private final int color;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path(), area = new Path(), grid = new Path();
    private final float d, sd;
    private double lo = 0, hi = 1, step = 1;
    private boolean empty;
    private ScrubData.Point cursor;
    private String scrubLabel = "数值", scrubUnit = "";

    LineAreaChart(Context c, List<Sample> samples, int color, String emptyText) {
        super(c);
        this.color = color;
        this.emptyText = emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        for (Sample s : samples) {
            float m = ChartMath.minuteOfDay(s.startMillis);
            if (m >= 0 && m <= 1440) points.add(new float[]{m, (float) s.value});
        }
        points.sort((a, b) -> Float.compare(a[0], b[0]));
        empty = points.isEmpty();
        if (!empty) {
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
            for (float[] p : points) { min = Math.min(min, p[1]); max = Math.max(max, p[1]); }
            double[] ax = ChartMath.axis(min, max, 4);
            lo = ax[0]; hi = ax[1]; step = ax[2];
        }
        setContentDescription(empty ? emptyText : "24 小时趋势图，共 " + points.size() + " 条记录");
        ScrubHelper.install(this);
    }

    /** 设置气泡用的指标名与单位（如 "心率", "bpm"）。 */
    LineAreaChart scrub(String label, String unit) {
        scrubLabel = label == null ? "数值" : label;
        scrubUnit = unit == null ? "" : unit;
        scrubPoints.clear();
        for (float[] p : points) {
            scrubPoints.add(new ScrubData.Point(p[0], p[1], fmtValue(p[1]), null));
        }
        return this;
    }

    private String fmtValue(double v) {
        String n = ChartMath.fmt(v);
        return scrubUnit.isEmpty() ? n : n + " " + scrubUnit;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (empty || w <= 0 || h <= 0) { ChartMath.drawEmpty(canvas, paint, this, emptyText); return; }
        float leftPad = 34 * d, right = 8 * d, top = 6 * d, bottomPad = 20 * d;
        float plotW = w - leftPad - right, plotH = h - top - bottomPad;
        if (plotW <= 0 || plotH <= 0) return;

        // grid + y labels
        grid.reset();
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        paint.setTextSize(9.5f * sd);
        for (double v = lo; v <= hi + step * 0.01; v += step) {
            float y = y(v, top, plotH);
            grid.moveTo(leftPad, y); grid.lineTo(w - right, y);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(ChartMath.fmt(v), leftPad - 4 * d, y + 3.2f * d, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Ui.LINE);
        canvas.drawPath(grid, paint);
        paint.setPathEffect(null);

        // x labels
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        for (int i = 0; i < ChartMath.X_LABELS.length; i++) {
            float x = leftPad + plotW * i / (float) (ChartMath.X_LABELS.length - 1);
            paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == ChartMath.X_LABELS.length - 1 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            canvas.drawText(ChartMath.X_LABELS[i], x, h - 4 * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);

        // series (bucket to 10-min averages when dense)
        List<float[]> series = bucketize(points);
        float base = top + plotH;
        float lineWidth = 1.9f * d;
        paint.setStrokeWidth(lineWidth);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        List<float[]> segment = new ArrayList<>();
        for (int i = 0; i <= series.size(); i++) {
            boolean brk = i == series.size()
                    || (i > 0 && series.get(i)[0] - series.get(i - 1)[0] > 50f);
            if (brk && !segment.isEmpty()) {
                drawSegment(canvas, segment, leftPad, plotW, top, plotH, base);
                segment = new ArrayList<>();
            }
            if (i < series.size()) segment.add(series.get(i));
        }
        drawCursor(canvas, leftPad, plotW, top, plotH, base, w);
    }

    private void drawCursor(Canvas canvas, float leftPad, float plotW, float top, float plotH, float base, float w) {
        if (cursor == null) return;
        float x = leftPad + cursor.minute / 1440f * plotW;
        float cy = y(cursor.value, top, plotH);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d));
        paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.75f));
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        canvas.drawLine(x, top, x, base, paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.CARD);
        canvas.drawCircle(x, cy, 5.4f * d, paint);
        paint.setColor(color);
        canvas.drawCircle(x, cy, 3.6f * d, paint);
    }

    private void drawSegment(Canvas canvas, List<float[]> seg, float leftPad, float plotW, float top, float plotH, float base) {
        line.reset();
        for (int i = 0; i < seg.size(); i++) {
            float x = leftPad + seg.get(i)[0] / 1440f * plotW;
            float y = y(seg.get(i)[1], top, plotH);
            if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
        }
        if (seg.size() == 1) {
            float x = leftPad + seg.get(0)[0] / 1440f * plotW;
            float y = y(seg.get(0)[1], top, plotH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawCircle(x, y, 2.6f * d, paint);
            paint.setStyle(Paint.Style.STROKE);
            return;
        }
        // gradient area
        area.set(line);
        float lastX = leftPad + seg.get(seg.size() - 1)[0] / 1440f * plotW;
        float firstX = leftPad + seg.get(0)[0] / 1440f * plotW;
        area.lineTo(lastX, base);
        area.lineTo(firstX, base);
        area.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, top, 0, base,
                MonetPalette.alpha(color, 0.30f), MonetPalette.alpha(color, 0.0f), Shader.TileMode.CLAMP));
        canvas.drawPath(area, paint);
        paint.setShader(null);
        // line
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        paint.setStrokeWidth(1.9f * d);
        canvas.drawPath(line, paint);
    }

    private float y(double v, float top, float plotH) {
        return top + plotH * (float) (1 - (v - lo) / (hi - lo));
    }

    private static List<float[]> bucketize(List<float[]> pts) {
        if (pts.size() <= 160) return pts;
        float[] sum = new float[144], cnt = new float[144];
        for (float[] p : pts) {
            int b = Math.min(143, Math.max(0, (int) (p[0] / 10f)));
            sum[b] += p[1]; cnt[b]++;
        }
        List<float[]> out = new ArrayList<>();
        for (int b = 0; b < 144; b++) if (cnt[b] > 0) out.add(new float[]{b * 10f + 5f, sum[b] / cnt[b]});
        return out;
    }

    // ---- Scrubbable ----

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