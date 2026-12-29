package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import io.github.xleaptic.protocol.Sample;

/** 健康指标卡片的迷你 Sparkline（v0.7）：数值折线 + 淡面积；睡眠为分期阶梯线；无数据只画基线。 */
final class HealthSparkView extends View {
    private final List<float[]> pts = new ArrayList<>();
    private final int color;
    private final String emptyText;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path(), area = new Path();
    private final float d, sd;
    private final boolean step;
    private double lo = 0, hi = 1;
    private boolean empty = true;

    private HealthSparkView(Context c, int color, boolean step, String emptyText) {
        super(c);
        this.color = color;
        this.step = step;
        this.emptyText = emptyText == null ? "" : emptyText;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
    }

    static HealthSparkView lines(Context c, int color, List<Sample> samples, String emptyText) {
        HealthSparkView v = new HealthSparkView(c, color, false, emptyText);
        if (samples != null) {
            for (Sample s : samples) {
                float m = ChartMath.minuteOfDay(s.startMillis);
                if (m >= 0 && m <= 1440) v.pts.add(new float[]{m, (float) s.value});
            }
        }
        v.pts.sort((a, b) -> Float.compare(a[0], b[0]));
        v.finish();
        return v;
    }

    /** 睡眠分期迷你阶梯：横轴按睡眠实际起止跨度归一，纵轴为阶段深度（深睡最高）。 */
    static HealthSparkView sleep(Context c, int color, List<Sample> samples, String emptyText) {
        HealthSparkView v = new HealthSparkView(c, color, true, emptyText);
        if (samples != null) {
            List<Sample> list = new ArrayList<>();
            for (Sample s : samples) {
                if (s.endMillis > s.startMillis && (int) s.value >= 2 && (int) s.value <= 5) list.add(s);
            }
            list.sort(Comparator.comparingLong(s -> s.startMillis));
            if (!list.isEmpty()) {
                long t0 = list.get(0).startMillis, t1 = list.get(list.size() - 1).endMillis;
                float span = Math.max(1, t1 - t0);
                for (Sample s : list) {
                    float x0 = (s.startMillis - t0) / span * 1440f;
                    float x1 = (s.endMillis - t0) / span * 1440f;
                    float level = stageLevel((int) s.value);
                    v.pts.add(new float[]{x0, level});
                    v.pts.add(new float[]{x1, level});
                }
            }
        }
        v.finish();
        return v;
    }

    private static float stageLevel(int stage) {
        if (stage == 5) return 1f;
        if (stage == 4) return 2f;
        if (stage == 2) return 3f;
        return 4f;
    }

    private void finish() {
        empty = pts.isEmpty();
        if (empty) return;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (float[] p : pts) { min = Math.min(min, p[1]); max = Math.max(max, p[1]); }
        double range = max - min;
        if (range <= 0) range = Math.max(1, Math.abs(max) * 0.08);
        lo = min - range * 0.18;
        hi = max + range * 0.18;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (empty) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, d));
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.35f));
            paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(2 * d, h / 2f, w - 2 * d, h / 2f, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(9 * sd);
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(emptyText, w / 2f, h / 2f + 3.2f * sd, paint);
            paint.setTextAlign(Paint.Align.LEFT);
            return;
        }
        float left = 2 * d, right = 2 * d, top = 4 * d, bottom = 4 * d;
        float plotW = w - left - right, plotH = h - top - bottom;
        if (plotW <= 0 || plotH <= 0) return;
        line.reset();
        for (int i = 0; i < pts.size(); i++) {
            float x = left + pts.get(i)[0] / 1440f * plotW;
            float y = yy(pts.get(i)[1], top, plotH);
            if (i == 0) line.moveTo(x, y);
            else if (step) {
                float px = left + pts.get(i - 1)[0] / 1440f * plotW;
                float py = yy(pts.get(i - 1)[1], top, plotH);
                line.lineTo(x, py);
                line.lineTo(x, y);
            } else line.lineTo(x, y);
        }
        float base = top + plotH;
        float firstX = left + pts.get(0)[0] / 1440f * plotW;
        float lastX = left + pts.get(pts.size() - 1)[0] / 1440f * plotW;
        area.set(line);
        area.lineTo(lastX, base);
        area.lineTo(firstX, base);
        area.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, top, 0, base,
                MonetPalette.alpha(color, 0.26f), MonetPalette.alpha(color, 0.0f), Shader.TileMode.CLAMP));
        canvas.drawPath(area, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.7f * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
        canvas.drawPath(line, paint);
    }

    private float yy(double v, float top, float plotH) {
        return top + plotH * (float) (1 - (v - lo) / (hi - lo));
    }
}