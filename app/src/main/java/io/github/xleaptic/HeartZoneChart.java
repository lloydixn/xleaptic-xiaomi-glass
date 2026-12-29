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
 * 心率详情主图（T12 已确认预览）：折线 + 采样点 + 静息心率虚线 + 最高/最低极值标记；
 * 背景保留 60–100 bpm 灰色常规心率带；按压拖动显示时间/数值气泡（无周期图标）。
 */
final class HeartZoneChart extends View implements Scrubbable {
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M/d", Locale.ROOT);

    static final class Pt {
        final float x;        // 0..1440 归一坐标
        final double value;
        final String text, detail;

        Pt(float x, double value, String text, String detail) {
            this.x = x; this.value = value; this.text = text; this.detail = detail;
        }
    }

    private final List<Pt> pts = new ArrayList<>();
    private final List<ScrubData.Point> points = new ArrayList<>();
    private final boolean period;
    private final double resting;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path grid = new Path(), line = new Path();
    private final float d, sd;
    private double lo = 40, hi = 140, step = 20;
    private boolean empty = true;
    private int minIdx = -1, maxIdx = -1;
    private ScrubData.Point cursor;

    private HeartZoneChart(Context c, boolean period, double resting, String emptyText) {
        super(c);
        this.period = period;
        this.resting = resting;
        this.emptyText = emptyText == null ? "暂无心率记录" : emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    static HeartZoneChart day(Context c, List<Sample> samples, double resting) {
        HeartZoneChart v = new HeartZoneChart(c, false, resting, "当日暂无心率记录");
        if (samples != null) {
            for (Sample s : samples) {
                if (s.value <= 0) continue;
                float m = ChartMath.minuteOfDay(s.startMillis);
                if (m < 0 || m > 1440) continue;
                String detail = HM.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()))
                        + " · 心率 " + Math.round(s.value) + " bpm";
                v.pts.add(new Pt(m, s.value, Math.round(s.value) + " bpm", detail));
            }
        }
        v.pts.sort((a, b) -> Float.compare(a.x, b.x));
        v.finish();
        return v;
    }

    /** recentDays 按新→旧传入（index 0 为选中日）；图上按旧→新从左到右。 */
    static HeartZoneChart period(Context c, List<DayLog> recentDays, int count, double resting) {
        HeartZoneChart v = new HeartZoneChart(c, true, resting, "近周期暂无心率记录");
        if (recentDays != null) {
            int limit = Math.min(recentDays.size(), Math.max(1, count));
            List<DayLog> ordered = new ArrayList<>();
            for (int i = limit - 1; i >= 0; i--) {
                DayLog d = recentDays.get(i);
                if (d != null && !d.get(Sample.HEART_RATE).isEmpty()) ordered.add(d);
            }
            int n = ordered.size();
            for (int i = 0; i < n; i++) {
                DayLog day = ordered.get(i);
                List<Sample> list = day.get(Sample.HEART_RATE);
                double sum = 0, mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
                int valid = 0;
                for (Sample s : list) {
                    if (s.value <= 0) continue;
                    sum += s.value;
                    mn = Math.min(mn, s.value);
                    mx = Math.max(mx, s.value);
                    valid++;
                }
                if (valid == 0) continue;
                double avg = sum / valid;
                float x = n <= 1 ? 720f : i * 1440f / (n - 1);
                String label = MD.format(day.date);
                String detail = label + " · 日均 " + Math.round(avg) + " bpm · "
                        + Math.round(mn) + "–" + Math.round(mx) + " bpm";
                v.pts.add(new Pt(x, avg, Math.round(avg) + " bpm", detail));
            }
        }
        v.finish();
        return v;
    }

    private void finish() {
        empty = pts.isEmpty();
        if (empty) return;
        double min = Math.min(60, resting > 0 ? resting : 60), max = 100;
        minIdx = 0;
        maxIdx = 0;
        for (int i = 0; i < pts.size(); i++) {
            Pt p = pts.get(i);
            min = Math.min(min, p.value);
            max = Math.max(max, p.value);
            if (p.value < pts.get(minIdx).value) minIdx = i;
            if (p.value > pts.get(maxIdx).value) maxIdx = i;
        }
        double[] ax = ChartMath.axis(min - 4, max + 4, 4);
        lo = ax[0]; hi = ax[1]; step = ax[2];
        for (Pt p : pts) points.add(new ScrubData.Point(p.x, p.value, p.text, p.detail));
        points.sort((a, b) -> Float.compare(a.minute, b.minute));
        setContentDescription(empty ? emptyText : "心率折线图，可左右拖动查看数值");
    }

    private float plotLeft() { return 32 * d; }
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

        // 灰色常规心率带 60..100
        float bandTop = y(100, top, plotH), bandBottom = y(60, top, plotH);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(MonetPalette.alpha(Ui.TEXT3, Ui.DARK ? 0.16f : 0.11f));
        canvas.drawRect(left, bandTop, left + plotW, bandBottom, paint);

        // grid + y labels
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

        // 静息心率虚线
        if (resting > 0 && resting >= lo && resting <= hi) {
            float ry = y(resting, top, plotH);
            paint.setColor(Ui.WARNING);
            paint.setStrokeWidth(1.4f * d);
            paint.setPathEffect(new DashPathEffect(new float[]{5 * d, 4 * d}, 0));
            canvas.drawLine(left, ry, left + plotW, ry, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(8.5f * sd);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setColor(Ui.WARNING);
            canvas.drawText("静息 " + Math.round(resting), left + 4 * d, ry - 3 * d, paint);
        }

        // 折线
        line.reset();
        for (int i = 0; i < pts.size(); i++) {
            float x = left + pts.get(i).x / 1440f * plotW;
            float yv = y(pts.get(i).value, top, plotH);
            if (i == 0) line.moveTo(x, yv); else line.lineTo(x, yv);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(HealthTokens.heart());
        paint.setStrokeWidth(2.0f * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(line, paint);

        // 采样点
        paint.setStyle(Paint.Style.FILL);
        float dotR = pts.size() > 48 ? 2.0f * d : 2.5f * d;
        for (Pt p : pts) {
            float x = left + p.x / 1440f * plotW;
            float yv = y(p.value, top, plotH);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, yv, dotR + 1.0f * d, paint);
            paint.setColor(HealthTokens.heart());
            canvas.drawCircle(x, yv, dotR, paint);
        }

        // 极值标记（最高 / 最低）
        if (pts.size() > 1) {
            markExtreme(canvas, pts.get(maxIdx), left, top, plotW, plotH,
                    "最高 " + Math.round(pts.get(maxIdx).value), true);
            markExtreme(canvas, pts.get(minIdx), left, top, plotW, plotH,
                    "最低 " + Math.round(pts.get(minIdx).value), false);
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
            canvas.drawText(axisLabel(0), left, h - 4 * d, paint);
            if (pts.size() > 2) {
                paint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(axisLabel(pts.size() / 2), left + plotW / 2f, h - 4 * d, paint);
            }
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(axisLabel(pts.size() - 1), left + plotW, h - 4 * d, paint);
        }

        // 游标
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
            paint.setColor(HealthTokens.heart());
            canvas.drawCircle(x, cy, 3.6f * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private void markExtreme(Canvas canvas, Pt p, float left, float top, float plotW, float plotH,
                             String label, boolean high) {
        if (Math.abs(pts.get(maxIdx).value - pts.get(minIdx).value) < 0.001) return;
        float x = left + p.x / 1440f * plotW;
        float yv = y(p.value, top, plotH);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f * d);
        paint.setColor(high ? Ui.DANGER : HealthTokens.spo2());
        canvas.drawCircle(x, yv, 5.6f * d, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(8.5f * sd);
        paint.setTextAlign(Paint.Align.CENTER);
        float tx = Math.max(left + 26 * d, Math.min(left + plotW - 26 * d, x));
        float ty = high ? Math.max(top + 9 * d, yv - 9 * d) : Math.min(top + plotH - 2 * d, yv + 16 * d);
        paint.setColor(Ui.TEXT2);
        canvas.drawText(label, tx, ty, paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private String axisLabel(int index) {
        Pt p = pts.get(Math.max(0, Math.min(pts.size() - 1, index)));
        int dot = p.detail == null ? -1 : p.detail.indexOf(' ');
        return dot > 0 ? p.detail.substring(0, dot) : "";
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

    @Override public String scrubLabel() { return "心率"; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return HealthTokens.heart(); }
}