package io.github.xleaptic;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Locale;

/** Shared chart maths: minute-of-day mapping, nice axis ticks, empty-state drawing. */
final class ChartMath {
    private ChartMath() {}

    static float minuteOfDay(long millis) {
        LocalTime t = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalTime();
        return t.toSecondOfDay() / 60f;
    }

    static double niceStep(double raw) {
        if (raw <= 0 || Double.isNaN(raw) || Double.isInfinite(raw)) return 1;
        double exp = Math.floor(Math.log10(raw));
        double f = raw / Math.pow(10, exp);
        double nice = f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10;
        return nice * Math.pow(10, exp);
    }

    /** Returns {lo, hi, step} covering [min, max] with at most ~ticks intervals. */
    static double[] axis(double min, double max, int ticks) {
        if (max < min) { double t = min; min = max; max = t; }
        double range = max - min;
        if (range <= 0) range = Math.max(1, Math.abs(max) * 0.12);
        double step = niceStep(range / Math.max(1, ticks));
        double lo = Math.floor(min / step) * step;
        double hi = Math.ceil(max / step) * step;
        if (hi - lo < step) hi = lo + step;
        return new double[]{lo, hi, step};
    }

    static String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 0.05) return String.valueOf(Math.round(v));
        return String.format(Locale.ROOT, "%.1f", v);
    }

    static final String[] X_LABELS = {"00:00", "06:00", "12:00", "18:00", "24:00"};

    static void drawEmpty(Canvas canvas, Paint paint, View v, String message) {
        float d = v.getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d));
        paint.setColor(Ui.LINE);
        paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{4 * d, 4 * d}, 0));
        float y = v.getHeight() / 2f;
        canvas.drawLine(8 * d, y, v.getWidth() - 8 * d, y, paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(11 * v.getResources().getDisplayMetrics().scaledDensity);
        paint.setColor(Ui.TEXT3);
        canvas.drawText(message, v.getWidth() / 2f, y - 8 * d, paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }
}