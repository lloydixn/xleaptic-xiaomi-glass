package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 详情页近 7 日趋势：折线 + 参考带，按住左右拖动查看某一天。
 * 缺失日不连线、不补值。压力的带子是预览中的放松区分级 0–30，不是医学基线。
 */
final class SevenDayTrendView extends View implements Scrubbable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private final List<Double> values = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private final List<ScrubData.Point> points = new ArrayList<>();
    private boolean hasBand;
    private double bandLow, bandHigh;
    private String bandLabel = "";
    private int color;
    private String unit = "";
    private ScrubData.Point cursor;
    private float plotLeft, plotWidth, plotTop, plotBottom;

    SevenDayTrendView(Context context) {
        super(context);
        d = context.getResources().getDisplayMetrics().density;
        ScrubHelper.install(this);
    }

    void set(List<Double> dayValues, List<String> dayLabels, boolean band, double low, double high,
             String label, int lineColor, String valueUnit) {
        values.clear();
        labels.clear();
        if (dayValues != null) values.addAll(dayValues);
        if (dayLabels != null) labels.addAll(dayLabels);
        hasBand = band;
        bandLow = low;
        bandHigh = high;
        bandLabel = label == null ? "" : label;
        color = lineColor;
        unit = valueUnit == null ? "" : valueUnit;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        plotLeft = 8 * d;
        float right = 8 * d;
        plotTop = 16 * d;
        plotBottom = h - 22 * d;
        plotWidth = Math.max(1, w - plotLeft - right);
        float plotH = Math.max(1, plotBottom - plotTop);

        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        int n = values.size();
        for (Double v : values) {
            if (v == null) continue;
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        if (hasBand) {
            min = Math.min(min, bandLow);
            max = Math.max(max, bandHigh);
        }
        if (!Double.isFinite(min) || !Double.isFinite(max)) {
            min = 0;
            max = 1;
        }
        if (max - min < 0.001) {
            min -= 1;
            max += 1;
        }
        double pad = (max - min) * 0.12;
        min -= pad;
        max += pad;

        if (hasBand) {
            float yHi = y(bandHigh, min, max, plotTop, plotH);
            float yLo = y(bandLow, min, max, plotTop, plotH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(MonetPalette.alpha(color, 0.14f));
            canvas.drawRect(plotLeft, yHi, plotLeft + plotWidth, yLo, paint);
            paint.setColor(Ui.TEXT3);
            paint.setTextSize(10 * d);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(bandLabel, plotLeft + plotWidth - 2 * d, Math.max(plotTop + 10 * d, yHi + 12 * d), paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }

        points.clear();
        Path path = new Path();
        boolean started = false;
        for (int i = 0; i < n; i++) {
            Double v = values.get(i);
            float x = n <= 1 ? plotLeft + plotWidth / 2f : plotLeft + plotWidth * i / (n - 1);
            if (v == null) {
                started = false;
                continue;
            }
            float yy = y(v, min, max, plotTop, plotH);
            if (!started) {
                path.moveTo(x, yy);
                started = true;
            } else {
                path.lineTo(x, yy);
            }
            String label = i < labels.size() ? labels.get(i) : "";
            String text = format(v) + (unit.isEmpty() ? "" : " " + unit);
            float minute = n <= 1 ? 0f : 1440f * i / (n - 1);
            points.add(new ScrubData.Point(minute, v, text, label));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawCircle(x, yy, 3.2f * d, paint);
            if (i < labels.size()) {
                paint.setColor(Ui.TEXT3);
                paint.setTextSize(9 * d);
                paint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(labels.get(i), x, h - 6 * d, paint);
                paint.setTextAlign(Paint.Align.LEFT);
            }
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f * d);
        paint.setColor(color);
        canvas.drawPath(path, paint);

        if (cursor != null) {
            paint.setStrokeWidth(1.2f * d);
            paint.setColor(Ui.TEXT2);
            float cx = plotLeft + plotWidth * cursor.minute / 1440f;
            canvas.drawLine(cx, plotTop, cx, plotBottom, paint);
        }
        if (points.isEmpty()) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.TEXT3);
            paint.setTextSize(12 * d);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("近 7 日暂无记录", w / 2f, h / 2f, paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }
    }

    private static float y(double v, double min, double max, float top, float plotH) {
        return top + plotH * (float) (1 - (v - min) / (max - min));
    }

    private static String format(double v) {
        return v == Math.rint(v) ? String.valueOf(Math.round(v)) : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    @Override public ScrubData.Point scrubbedNearest(float x) {
        return points.isEmpty() ? null : ScrubData.nearest(points, x);
    }
    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }
    @Override public float scrubPlotLeft() { return plotLeft; }
    @Override public float scrubPlotWidth() { return plotWidth; }
    @Override public float scrubPlotTop() { return plotTop; }
    @Override public String scrubLabel() { return "近7日"; }
    @Override public boolean scrubPersist() { return false; }
    @Override public int scrubColor() { return color; }
}
