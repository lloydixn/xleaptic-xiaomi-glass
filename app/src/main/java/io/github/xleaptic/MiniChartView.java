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
 * 首页分块卡片用的紧凑迷你图（v0.6.1）：折线 / 柱状两种形态，无纵轴刻度，仅 00/12/24 横轴；
 * 折线统一为「折线 + 淡渐变面积」，相邻点始终连线（不因长间隔断开），点稀时按 30/60 分钟分桶取均值；
 * 支持按住横向拖动 scrub（吸附最近点、{@link ScrubHelper#FADE_MS} 气泡淡出）。
 */
final class MiniChartView extends View implements Scrubbable {
    static final int LINE = 0, BAR = 1, DOT = 2;

    private final List<ScrubData.Point> points = new ArrayList<>();
    private final int mode, color;
    private final String label, unit, emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path(), area = new Path();
    private final float d, sd;
    private double lo = 0, hi = 1;
    private boolean empty;
    private ScrubData.Point cursor;

    /** 由原始 Sample 构建（折线；血氧等原 dots 工厂内部同样走折线）。 */
    static MiniChartView lines(Context c, List<Sample> samples, int color, String label, String unit, String emptyText) {
        MiniChartView v = new MiniChartView(c, LINE, color, label, unit, emptyText);
        if (samples != null) for (Sample s : samples) {
            float m = ChartMath.minuteOfDay(s.startMillis);
            if (m >= 0 && m <= 1440) v.add(m, s.value);
        }
        v.finish();
        return v;
    }

    /** 兼容旧调用方：血氧等散点工厂，内部走折线 + 面积，不再画孤立圆点。 */
    static MiniChartView dots(Context c, List<Sample> samples, int color, String label, String unit, String emptyText) {
        return lines(c, samples, color, label, unit, emptyText);
    }

    /** 24 根等宽柱（每小时均值/汇总）。 */
    static MiniChartView bars(Context c, float[] bins, int color, String label, String unit, double suggestedMax, String emptyText) {
        MiniChartView v = new MiniChartView(c, BAR, color, label, unit, emptyText);
        v.barBins = bins;
        if (bins != null) for (int i = 0; i < bins.length; i++) {
            if (Float.isNaN(bins[i]) || bins[i] <= 0) continue;
            v.add((i + (bins.length == 24 ? 0.5f : 0.5f)) * 1440f / bins.length, bins[i]);
        }
        v.barMax = suggestedMax;
        v.finish();
        return v;
    }

    private float[] barBins;
    private double barMax;

    private MiniChartView(Context c, int mode, int color, String label, String unit, String emptyText) {
        super(c);
        this.mode = mode;
        this.color = color;
        this.label = label == null ? "数值" : label;
        this.unit = unit == null ? "" : unit;
        this.emptyText = emptyText == null ? "暂无数据" : emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    private void add(float minute, double value) {
        String n = ChartMath.fmt(value);
        points.add(new ScrubData.Point(minute, value, unit.isEmpty() ? n : n + " " + unit, null));
    }

    /**
     * 连线/分桶纯函数（可单测）：把 {minute, value} 点按 {@code bucketMinutes} 分桶取均值，
     * 返回按分钟升序的 {minute, value} 桶心序列；空输入返回空数组。桶内无点不补值。
     */
    static float[][] lineSeries(float[][] pts, int bucketMinutes) {
        if (pts == null || pts.length == 0) return new float[0][];
        int bucket = bucketMinutes <= 0 ? 30 : bucketMinutes;
        int slots = 1440 / bucket + 1;
        double[] sum = new double[slots];
        int[] cnt = new int[slots];
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (float[] p : pts) {
            if (p == null || p.length < 2) continue;
            int b = Math.max(0, Math.min(slots - 1, (int) (p[0] / bucket)));
            sum[b] += p[1];
            cnt[b]++;
            min = Math.min(min, p[0]);
            max = Math.max(max, p[0]);
        }
        List<float[]> out = new ArrayList<>();
        for (int b = 0; b < slots; b++) {
            if (cnt[b] == 0) continue;
            out.add(new float[]{b * bucket + bucket / 2f, (float) (sum[b] / cnt[b])});
        }
        // 防御：桶心按时间排序后，若原始点分布跨桶心偏移，保持桶序即可；此处显式排序保证稳定。
        out.sort((a, b2) -> Float.compare(a[0], b2[0]));
        return out.toArray(new float[0][]);
    }

    private void finish() {
        points.sort((a, b) -> Float.compare(a.minute, b.minute));
        empty = points.isEmpty();
        if (empty) return;
        if (mode == BAR) {
            double max = 0;
            for (ScrubData.Point p : points) max = Math.max(max, p.value);
            hi = Math.max(max, barMax);
            if (hi <= 0) hi = 1;
            lo = 0;
        } else {
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
            for (ScrubData.Point p : points) { min = Math.min(min, p.value); max = Math.max(max, p.value); }
            double range = max - min;
            if (range <= 0) range = Math.max(1, Math.abs(max) * 0.08);
            lo = min - range * 0.15;
            hi = max + range * 0.15;
        }
        setContentDescription(label + (empty ? " 暂无数据" : " 24 小时趋势图，可左右拖动查看数值"));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (empty) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.TEXT3);
            paint.setTextSize(11 * sd);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(emptyText, w / 2f, h / 2f + 4 * sd, paint);
            paint.setTextAlign(Paint.Align.LEFT);
            return;
        }
        float left = 2 * d, right = 2 * d, top = 5 * d, bottom = 14 * d;
        float plotW = w - left - right, plotH = h - top - bottom;
        if (plotW <= 0 || plotH <= 0) return;

        if (mode == BAR && barBins != null && barBins.length > 0) {
            int n = barBins.length;
            float slot = plotW / n;
            float barW = Math.max(2 * d, Math.min(8 * d, slot * 0.56f));
            for (int i = 0; i < n; i++) {
                float v = barBins[i];
                if (Float.isNaN(v) || v <= 0) continue;
                float cx = left + slot * (i + 0.5f);
                float topY = top + plotH * (float) (1 - Math.min(1, v / hi));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(color);
                canvas.drawRoundRect(cx - barW / 2f, topY, cx + barW / 2f, top + plotH, 2 * d, 2 * d, paint);
            }
        } else {
            // 折线：点稀按 60min、中等 30min、密集 10min 分桶；相邻桶始终连线，不再因 75min 断开。
            int bucket = points.size() <= 24 ? 60 : points.size() <= 72 ? 30 : 10;
            float[][] raw = new float[points.size()][2];
            for (int i = 0; i < points.size(); i++) {
                raw[i][0] = points.get(i).minute;
                raw[i][1] = (float) points.get(i).value;
            }
            float[][] series = lineSeries(raw, bucket);
            drawLine(canvas, series, left, plotW, top, plotH);
        }

        // x mini labels
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        paint.setTextSize(9 * sd);
        canvas.drawText("00:00", left, h - 2 * d, paint);
        paint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("12:00", left + plotW / 2f, h - 2 * d, paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("24:00", left + plotW, h - 2 * d, paint);
        paint.setTextAlign(Paint.Align.LEFT);

        if (cursor != null) {
            float x = left + cursor.minute / 1440f * plotW;
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.70f));
            paint.setStrokeWidth(Math.max(1f, d * 0.9f));
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(x, top, x, top + plotH, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            float cy = yy(cursor.value, top, plotH);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, cy, 5 * d, paint);
            paint.setColor(color);
            canvas.drawCircle(x, cy, 3.2f * d, paint);
        }
    }

    private void drawLine(Canvas canvas, float[][] series, float left, float plotW, float top, float plotH) {
        if (series.length == 0) return;
        path.reset();
        for (int i = 0; i < series.length; i++) {
            float x = left + series[i][0] / 1440f * plotW;
            float y = yy(series[i][1], top, plotH);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        // 完全只有一个点：用极小圆点表示（不画一串散点）。
        if (series.length == 1) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawCircle(left + series[0][0] / 1440f * plotW, yy(series[0][1], top, plotH), 2.4f * d, paint);
            return;
        }
        float base = top + plotH;
        area.set(path);
        area.lineTo(left + series[series.length - 1][0] / 1440f * plotW, base);
        area.lineTo(left + series[0][0] / 1440f * plotW, base);
        area.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, top, 0, base, MonetPalette.alpha(color, 0.26f),
                MonetPalette.alpha(color, 0f), Shader.TileMode.CLAMP));
        canvas.drawPath(area, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        paint.setStrokeWidth(1.7f * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(path, paint);
    }

    private float yy(double v, float top, float plotH) {
        if (hi <= lo) return top + plotH / 2f;
        return top + plotH * (float) (1 - (v - lo) / (hi - lo));
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return empty ? null : ScrubData.nearest(points, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return 2 * d; }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - 4 * d); }

    @Override public float scrubPlotTop() { return 16 * d; }

    @Override public String scrubLabel() { return label; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return color; }
}
