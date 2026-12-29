package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * 基线对比条：横轴上画出参考区间带，当前值用圆点标出。
 * 没有参考区间时只画当前值点，不画区间带。
 */
final class BaselineBarView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private double value = Double.NaN;
    private double low, high;
    private boolean hasRange;
    private int bandColor, dotColor, trackColor;

    BaselineBarView(Context context) {
        super(context);
    }

    void set(Double current, boolean range, double rangeLow, double rangeHigh, int band, int dot, int track) {
        value = current == null ? Double.NaN : current;
        hasRange = range;
        low = rangeLow;
        high = rangeHigh;
        bandColor = band;
        dotColor = dot;
        trackColor = track;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cy = h / 2f;
        float left = h * 0.45f, right = w - h * 0.45f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(trackColor);
        canvas.drawRoundRect(left, cy - h * 0.12f, right, cy + h * 0.12f, h * 0.12f, h * 0.12f, paint);

        double min = hasRange ? low : (Double.isNaN(value) ? 0 : value);
        double max = hasRange ? high : (Double.isNaN(value) ? 1 : value);
        if (!Double.isNaN(value)) {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        double span = max - min;
        double pad = span <= 0 ? 1 : span * 0.35;
        min -= pad;
        max += pad;
        if (max <= min) max = min + 1;

        if (hasRange) {
            float x1 = xOf(low, min, max, left, right);
            float x2 = xOf(high, min, max, left, right);
            paint.setColor(bandColor);
            canvas.drawRoundRect(x1, cy - h * 0.28f, x2, cy + h * 0.28f, h * 0.18f, h * 0.18f, paint);
        }
        if (!Double.isNaN(value)) {
            float x = xOf(value, min, max, left, right);
            paint.setColor(dotColor);
            canvas.drawCircle(x, cy, h * 0.28f, paint);
        }
    }

    private static float xOf(double v, double min, double max, float left, float right) {
        double t = (v - min) / (max - min);
        if (t < 0) t = 0;
        if (t > 1) t = 1;
        return left + (float) t * (right - left);
    }
}
