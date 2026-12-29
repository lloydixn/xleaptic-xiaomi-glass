package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * Hypnogram-style sleep stage bar: rows 清醒 / REM / 浅睡 / 深睡, segments mapped across the night
 * with connectors. Degrades to an empty state when only an unclassified duration exists.
 */
final class SleepStageBar extends View {
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private final List<Sample> segments = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d, sd;
    private long t0, t1;
    private boolean empty = true;

    SleepStageBar(Context c, List<Sample> samples) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        boolean classified = false;
        for (Sample s : samples) {
            int stage = (int) s.value;
            if (stage < 2 || stage > 5) continue;
            classified = true;
            segments.add(s);
        }
        if (classified) {
            segments.sort(Comparator.comparingLong(s -> s.startMillis));
            t0 = Long.MAX_VALUE; t1 = Long.MIN_VALUE;
            for (Sample s : segments) {
                if (s.endMillis <= s.startMillis) continue;
                t0 = Math.min(t0, s.startMillis); t1 = Math.max(t1, s.endMillis);
            }
            empty = t1 <= t0;
        }
        setContentDescription(empty ? "暂无睡眠分期数据" : "睡眠阶段图，共 " + segments.size() + " 段");
    }

    boolean isEmpty() { return empty; }

    private int colorOf(int stage) {
        if (stage == 5) return Ui.SLEEP_AWAKE;
        if (stage == 4) return Ui.SLEEP_REM;
        if (stage == 3) return Ui.SLEEP_DEEP;
        return Ui.SLEEP_LIGHT;
    }

    private int rowOf(int stage) {
        if (stage == 5) return 0;
        if (stage == 4) return 1;
        if (stage == 2) return 2;
        return 3;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (empty || w <= 0 || h <= 0) { ChartMath.drawEmpty(canvas, paint, this, "暂无睡眠分期数据"); return; }
        float left = 6 * d, right = 6 * d, top = 6 * d, bottomPad = 18 * d;
        float plotW = w - left - right, plotH = h - top - bottomPad;
        float rowH = plotH / 4f;
        float barH = Math.min(8 * d, rowH * 0.62f);
        long span = t1 - t0;
        // connector step lines between consecutive classified segments
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f * d);
        paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.55f));
        float prevX = -1, prevCy = -1;
        for (Sample s : segments) {
            if (s.endMillis <= s.startMillis) continue;
            int row = rowOf((int) s.value);
            float x0 = left + (s.startMillis - t0) / (float) span * plotW;
            float x1 = left + (s.endMillis - t0) / (float) span * plotW;
            float cy = top + rowH * row + rowH / 2f;
            if (prevX >= 0) {
                canvas.drawLine(prevX, prevCy, prevX, cy, paint);
                canvas.drawLine(prevX, cy, x0, cy, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(colorOf((int) s.value));
            float r = barH / 2f;
            canvas.drawRoundRect(x0, cy - r, Math.max(x1, x0 + 1.6f * d), cy + r, r, r, paint);
            prevX = Math.max(x1, x0 + 1.6f * d);
            prevCy = cy;
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT3);
        paint.setTextSize(9.5f * sd);
        ZoneId zone = ZoneId.systemDefault();
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(HM.format(Instant.ofEpochMilli(t0).atZone(zone)), left, h - 4 * d, paint);
        paint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(HM.format(Instant.ofEpochMilli(t1).atZone(zone)), w - right, h - 4 * d, paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }
}