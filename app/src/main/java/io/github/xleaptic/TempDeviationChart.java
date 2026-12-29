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
 * 体温基线偏差折线（v0.7）：纵轴为相对基线的 ±°C（0.0 为基准，不显示绝对温度坐标），
 * 高于基线红色填充、低于基线蓝色填充；支持按压拖动查看实际温度与偏差。
 */
final class TempDeviationChart extends View implements Scrubbable {
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M/d", Locale.ROOT);

    static final class Pt {
        final float x;
        final double deviation, actual;
        final String detail;

        Pt(float x, double deviation, double actual, String detail) {
            this.x = x; this.deviation = deviation; this.actual = actual; this.detail = detail;
        }
    }

    private final List<Pt> pts = new ArrayList<>();
    private final List<ScrubData.Point> points = new ArrayList<>();
    private final boolean period;
    private final double baseline;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path(), areaPos = new Path(), areaNeg = new Path(), grid = new Path();
    private final float d, sd;
    private double bound = 0.5, step = 0.2;
    private boolean empty = true;
    private ScrubData.Point cursor;

    private TempDeviationChart(Context c, boolean period, double baseline, String emptyText) {
        super(c);
        this.period = period;
        this.baseline = baseline;
        this.emptyText = emptyText == null ? "暂无体温记录" : emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    static TempDeviationChart day(Context c, List<Sample> samples, double baseline) {
        TempDeviationChart v = new TempDeviationChart(c, false, baseline, "当日暂无体温记录");
        if (baseline > 0 && samples != null) {
            for (Sample s : samples) {
                float m = ChartMath.minuteOfDay(s.startMillis);
                if (m < 0 || m > 1440) continue;
                double dev = s.value - baseline;
                String detail = HM.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()))
                        + " · " + String.format(Locale.ROOT, "%.2f°C", s.value)
                        + " · " + signed(dev);
                v.pts.add(new Pt(m, dev, s.value, detail));
            }
        }
        v.pts.sort((a, b) -> Float.compare(a.x, b.x));
        v.finish();
        return v;
    }

    static TempDeviationChart period(Context c, List<DayLog> recentDays, int count, double baseline) {
        TempDeviationChart v = new TempDeviationChart(c, true, baseline, "近周期暂无体温记录");
        if (baseline > 0 && recentDays != null) {
            int limit = Math.min(recentDays.size(), Math.max(1, count));
            List<DayLog> ordered = new ArrayList<>();
            for (int i = limit - 1; i >= 0; i--) {
                DayLog d = recentDays.get(i);
                if (d != null && d.mean(Sample.TEMPERATURE) != null) ordered.add(d);
            }
            int n = ordered.size();
            for (int i = 0; i < n; i++) {
                DayLog day = ordered.get(i);
                double val = day.mean(Sample.TEMPERATURE);
                double dev = val - baseline;
                float x = n <= 1 ? 720f : i * 1440f / (n - 1);
                v.pts.add(new Pt(x, dev, val,
                        MD.format(day.date) + " · " + String.format(Locale.ROOT, "%.2f°C", val)
                                + " · " + signed(dev)));
            }
        }
        v.finish();
        return v;
    }

    private static String signed(double dev) {
        return (dev >= 0 ? "+" : "−") + String.format(Locale.ROOT, "%.2f°C", Math.abs(dev));
    }

    private void finish() {
        empty = pts.isEmpty() || baseline <= 0;
        if (empty) return;
        double maxAbs = 0.2;
        for (Pt p : pts) maxAbs = Math.max(maxAbs, Math.abs(p.deviation));
        bound = Math.ceil(maxAbs * 1.15 / 0.2) * 0.2;
        step = bound <= 0.4 ? 0.2 : 0.2;
        for (Pt p : pts) {
            points.add(new ScrubData.Point(p.x, p.actual,
                    String.format(Locale.ROOT, "%.2f°C", p.actual), p.detail));
        }
        points.sort((a, b) -> Float.compare(a.minute, b.minute));
        setContentDescription(empty ? emptyText : "体温基线偏差折线，可左右拖动查看数值");
    }

    private float plotLeft() { return 38 * d; }
    private float plotRight() { return 8 * d; }
    private float plotTop() { return 6 * d; }
    private float plotBottom() { return 20 * d; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (empty) {
            ChartMath.drawEmpty(canvas, paint, this, baseline <= 0 ? "基线收集中，暂无体温偏差曲线" : emptyText);
            return;
        }
        float left = plotLeft(), right = plotRight(), top = plotTop(), bottom = plotBottom();
        float plotW = w - left - right, plotH = h - top - bottom;
        if (plotW <= 0 || plotH <= 0) return;
        float zeroY = top + plotH / 2f;
        float unit = plotH / 2f / (float) bound;

        // y grid labels -bound .. 0 .. +bound
        grid.reset();
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9 * sd);
        int ticks = Math.round((float) (bound / 0.2));
        for (int i = -ticks; i <= ticks; i++) {
            double v = i * 0.2;
            float gy = (float) (zeroY - v * unit);
            if (i != 0) { grid.moveTo(left, gy); grid.lineTo(left + plotW, gy); }
            paint.setColor(i == 0 ? Ui.TEXT2 : Ui.TEXT3);
            paint.setTextAlign(Paint.Align.RIGHT);
            String label = i == 0 ? "0.0" : (v > 0 ? "+" : "−") + String.format(Locale.ROOT, "%.1f", Math.abs(v));
            if (i == 0 || i == ticks || i == -ticks || i == ticks / 2 || i == -ticks / 2)
                canvas.drawText(label, left - 4 * d, gy + 3.2f * d, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        paint.setColor(Ui.LINE);
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        canvas.drawPath(grid, paint);
        paint.setPathEffect(null);
        // zero baseline
        paint.setColor(Ui.TEXT3);
        paint.setStrokeWidth(1.2f * d);
        canvas.drawLine(left, zeroY, left + plotW, zeroY, paint);

        // build line
        line.reset();
        for (int i = 0; i < pts.size(); i++) {
            float x = left + pts.get(i).x / 1440f * plotW;
            float yv = (float) (zeroY - pts.get(i).deviation * unit);
            if (i == 0) line.moveTo(x, yv); else line.lineTo(x, yv);
        }
        float firstX = left + pts.get(0).x / 1440f * plotW;
        float lastX = left + pts.get(pts.size() - 1).x / 1440f * plotW;

        // red fill above zero
        areaPos.set(line);
        areaPos.lineTo(lastX, zeroY);
        areaPos.lineTo(firstX, zeroY);
        areaPos.close();
        canvas.save();
        canvas.clipRect(left, top, left + plotW, zeroY);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MonetPalette.alpha(Ui.DANGER, Ui.DARK ? 0.26f : 0.20f));
        canvas.drawPath(areaPos, paint);
        canvas.restore();

        // blue fill below zero
        areaNeg.set(line);
        areaNeg.lineTo(lastX, zeroY);
        areaNeg.lineTo(firstX, zeroY);
        areaNeg.close();
        canvas.save();
        canvas.clipRect(left, zeroY, left + plotW, top + plotH);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MonetPalette.alpha(HealthTokens.spo2(), Ui.DARK ? 0.28f : 0.22f));
        canvas.drawPath(areaNeg, paint);
        canvas.restore();

        // line
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(HealthTokens.temp());
        paint.setStrokeWidth(1.9f * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(line, paint);
        paint.setStyle(Paint.Style.FILL);
        for (Pt p : pts) {
            float x = left + p.x / 1440f * plotW;
            float yv = (float) (zeroY - p.deviation * unit);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, yv, 3.8f * d, paint);
            paint.setColor(p.deviation >= 0 ? Ui.DANGER : HealthTokens.spo2());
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
            paint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(dateOf(pts.get(0).detail), left, h - 4 * d, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(dateOf(pts.get(pts.size() - 1).detail), left + plotW, h - 4 * d, paint);
        }

        if (cursor != null) {
            float x = left + cursor.minute / 1440f * plotW;
            double dev = cursor.value - baseline;
            float cy = (float) (zeroY - dev * unit);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, d));
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.75f));
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(x, top, x, top + plotH, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, cy, 5.2f * d, paint);
            paint.setColor(HealthTokens.temp());
            canvas.drawCircle(x, cy, 3.4f * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private static String dateOf(String detail) {
        int sp = detail == null ? -1 : detail.indexOf(' ');
        return sp > 0 ? detail.substring(0, sp) : "";
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return points.isEmpty() ? null : ScrubData.nearest(points, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return plotLeft(); }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - plotLeft() - plotRight()); }

    @Override public float scrubPlotTop() { return 10 * d; }

    @Override public String scrubLabel() { return "体温"; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return HealthTokens.temp(); }
}