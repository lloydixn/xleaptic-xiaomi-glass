package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import io.github.xleaptic.protocol.Sample;

/**
 * 睡眠阶段条（紧凑单行，v0.6 首页睡眠宽块用）：按时间比例把整夜睡眠画成一条圆角彩带，
 * 颜色区分 清醒 / REM / 浅睡 / 深睡 / 未分期；无分期数据时显示「暂无睡眠分期」。
 */
final class SleepStripView extends View {
    private final List<Sample> segments = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d, sd;
    private long t0, t1;
    private boolean empty = true;

    SleepStripView(Context c, List<Sample> samples) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        if (samples != null) {
            for (Sample s : samples) {
                if (s.endMillis <= s.startMillis) continue;
                int stage = (int) s.value;
                if (stage < 2 || stage > 5) continue;
                segments.add(s);
            }
        }
        if (!segments.isEmpty()) {
            segments.sort(Comparator.comparingLong(s -> s.startMillis));
            t0 = Long.MAX_VALUE; t1 = Long.MIN_VALUE;
            for (Sample s : segments) { t0 = Math.min(t0, s.startMillis); t1 = Math.max(t1, s.endMillis); }
            empty = t1 <= t0;
        }
        setContentDescription(empty ? "暂无睡眠分期数据" : "睡眠阶段条，共 " + segments.size() + " 段");
    }

    boolean isEmpty() { return empty; }

    private int colorOf(int stage) {
        if (stage == 5) return Ui.SLEEP_AWAKE;
        if (stage == 4) return Ui.SLEEP_REM;
        if (stage == 2) return Ui.SLEEP_DEEP;
        return Ui.SLEEP_LIGHT;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float top = 2 * d, bottom = h - 2 * d;
        float radius = Math.min(6 * d, (bottom - top) / 2f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.LINE);
        canvas.drawRoundRect(0, top, w, bottom, radius, radius, paint);
        if (empty) {
            paint.setColor(Ui.TEXT3);
            paint.setTextSize(11 * sd);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("尚未同步睡眠分期", w / 2f, h / 2f + 4 * sd, paint);
            paint.setTextAlign(Paint.Align.LEFT);
            return;
        }
        long span = t1 - t0;
        canvas.save();
        canvas.clipRect(0, top, w, bottom);
        for (Sample s : segments) {
            float x0 = (s.startMillis - t0) / (float) span * w;
            float x1 = (s.endMillis - t0) / (float) span * w;
            paint.setColor(colorOf((int) s.value));
            canvas.drawRect(x0, top, Math.max(x1, x0 + 0.6f * d), bottom, paint);
        }
        canvas.restore();
        // 圆角遮罩边缘
        paint.setColor(Ui.LINE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d));
        canvas.drawRoundRect(0, top, w, bottom, radius, radius, paint);
    }
}