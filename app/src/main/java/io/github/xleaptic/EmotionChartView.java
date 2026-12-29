package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 全天情绪曲线（v0.6）：0–5 分、48 槽；两条虚线参考线 3.2（正向门槛）与 1.8（负向门槛）；
 * 点位按极性着色，缺失槽断开不连线。支持横向拖动出「时间 · 分值」气泡。
 */
final class EmotionChartView extends View implements Scrubbable {
    private final float[] slots;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path();
    private final float d, sd;
    private final List<ScrubData.Point> points = new ArrayList<>();
    private ScrubData.Point cursor;

    EmotionChartView(Context c, float[] slots) {
        super(c);
        this.slots = slots == null ? new float[EmotionEngine.SLOTS] : slots;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        for (int i = 0; i < Math.min(EmotionEngine.SLOTS, this.slots.length); i++) {
            float v = this.slots[i];
            if (Float.isNaN(v)) continue;
            points.add(new ScrubData.Point(i * 30f + 15f, v, String.format(java.util.Locale.ROOT, "%.1f / 5", v),
                    polarityOf(v)));
        }
        setContentDescription(points.isEmpty() ? "今日情绪曲线暂无数据" : "今日情绪曲线，共 " + points.size() + " 个时段有数据，可左右拖动查看");
        ScrubHelper.install(this);
    }

    private static String polarityOf(float v) {
        if (v >= EmotionEngine.POS_THRESHOLD) return "正向";
        if (v < EmotionEngine.NEG_THRESHOLD) return "负向";
        return "中立";
    }

    private float yOf(float v, float top, float plotH) {
        return top + plotH * (1 - Math.max(0, Math.min(5, v)) / 5f);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float left = 26 * d, right = 8 * d, top = 8 * d, bottom = 18 * d;
        float plotW = w - left - right, plotH = h - top - bottom;
        if (plotW <= 0 || plotH <= 0) return;

        // 参考线与 y 刻度
        paint.setTextSize(9.5f * sd);
        paint.setStrokeWidth(Math.max(1f, d * 0.8f));
        int[] ticks = {5, 3, 1, 0};
        for (int t : ticks) {
            float y = yOf(t, top, plotH);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(String.valueOf(t), left - 4 * d, y + 3.2f * d, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(Ui.LINE);
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(left, y, w - right, y, paint);
        }
        paint.setPathEffect(new DashPathEffect(new float[]{2 * d, 4 * d}, 0));
        paint.setColor(MonetPalette.alpha(Ui.SUCCESS, 0.55f));
        canvas.drawLine(left, yOf(EmotionEngine.POS_THRESHOLD, top, plotH), w - right, yOf(EmotionEngine.POS_THRESHOLD, top, plotH), paint);
        paint.setColor(MonetPalette.alpha(Ui.DANGER, 0.55f));
        canvas.drawLine(left, yOf(EmotionEngine.NEG_THRESHOLD, top, plotH), w - right, yOf(EmotionEngine.NEG_THRESHOLD, top, plotH), paint);
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        String[] xl = {"00:00", "06:00", "12:00", "18:00", "24:00"};
        for (int i = 0; i < xl.length; i++) {
            float x = left + plotW * i / 4f;
            paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            canvas.drawText(xl[i], x, h - 3 * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);

        if (points.isEmpty()) {
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(11 * sd);
            canvas.drawText("今日暂无情绪估算数据", w / 2f, top + plotH / 2f, paint);
            paint.setTextAlign(Paint.Align.LEFT);
            return;
        }

        // 连线（相邻点间隔 ≤ 90 分钟才连）
        line.reset();
        for (int i = 0; i < points.size(); i++) {
            ScrubData.Point p = points.get(i);
            float x = left + p.minute / 1440f * plotW;
            float y = yOf((float) p.value, top, plotH);
            boolean connect = i > 0 && p.minute - points.get(i - 1).minute <= 90f;
            if (i == 0 || !connect) line.moveTo(x, y); else line.lineTo(x, y);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(MonetPalette.alpha(Ui.TEXT2, 0.75f));
        paint.setStrokeWidth(1.8f * d);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawPath(line, paint);

        paint.setStyle(Paint.Style.FILL);
        for (ScrubData.Point p : points) {
            float x = left + p.minute / 1440f * plotW;
            float y = yOf((float) p.value, top, plotH);
            paint.setColor(MoodStripView.colorOf((float) p.value));
            canvas.drawCircle(x, y, 3.1f * d, paint);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, y, 1.1f * d, paint);
        }
        if (cursor != null) {
            float x = left + cursor.minute / 1440f * plotW;
            float y = yOf((float) cursor.value, top, plotH);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.75f));
            paint.setStrokeWidth(Math.max(1f, d));
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            canvas.drawLine(x, top, x, top + plotH, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, y, 5.6f * d, paint);
            paint.setColor(MoodStripView.colorOf((float) cursor.value));
            canvas.drawCircle(x, y, 3.8f * d, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return super.onTouchEvent(event);
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return points.isEmpty() ? null : ScrubData.nearest(points, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return 26 * d; }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - 26 * d - 8 * d); }

    @Override public float scrubPlotTop() { return 16 * d; }

    @Override public String scrubLabel() { return "情绪"; }

    @Override public boolean scrubPersist() { return false; }

    @Override public int scrubColor() { return cursor == null ? Ui.PRIMARY : MoodStripView.colorOf((float) cursor.value); }
}