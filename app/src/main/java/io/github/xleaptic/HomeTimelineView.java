package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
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
 * 首页 24 小时时间卷轴（v0.7）：同一 0–24h 轴上标记睡眠分期色块、运动色块 / 小时步数、压力峰值标记。
 * 支持按住横向拖动查看事件；全部使用 {@link HealthTokens} 语义色，浅色/深色同一布局。
 */
final class HomeTimelineView extends View implements Scrubbable {
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

    private final List<Sample> sleep = new ArrayList<>();
    private final List<DerivedMetrics.SportSession> sports = new ArrayList<>();
    private final float[] stepsHour = new float[24];
    private final float[] pressureHour = new float[24];
    private final List<Float> peaks = new ArrayList<>();
    private final List<ScrubData.Point> points = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float d, sd;
    private float stepsMax = 1;
    private boolean hasAny;
    private ScrubData.Point cursor;

    HomeTimelineView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
        setContentDescription("24 小时时间卷轴，可左右拖动查看睡眠、运动与压力事件");
    }

    void setData(DayLog day) {
        sleep.clear(); sports.clear(); peaks.clear(); points.clear();
        for (int i = 0; i < 24; i++) { stepsHour[i] = 0; pressureHour[i] = Float.NaN; }
        stepsMax = 1;
        hasAny = false;
        if (day != null && !day.empty()) {
            for (Sample s : day.get(Sample.SLEEP)) {
                if (s.endMillis <= s.startMillis) continue;
                int stage = (int) s.value;
                if (stage < 2 || stage > 5) continue;
                sleep.add(s);
                float m = ChartMath.minuteOfDay((s.startMillis + s.endMillis) / 2);
                points.add(new ScrubData.Point(m, stage, MetricDetailActivity.stage(stage) + " "
                        + Math.max(1, (s.endMillis - s.startMillis) / 60000) + " 分钟",
                        HM.format(Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()))
                                + "–" + HM.format(Instant.ofEpochMilli(s.endMillis).atZone(ZoneId.systemDefault()))
                                + " · " + MetricDetailActivity.stage(stage)));
                hasAny = true;
            }
            sleep.sort(Comparator.comparingLong(s -> s.startMillis));
            sports.addAll(DerivedMetrics.sports(day));
            for (DerivedMetrics.SportSession sp : sports) {
                float mid = ChartMath.minuteOfDay((sp.startMillis + sp.endMillis) / 2);
                points.add(new ScrubData.Point(mid, 0, "运动 " + Math.max(1, (sp.endMillis - sp.startMillis) / 60000) + " 分钟",
                        HM.format(Instant.ofEpochMilli(sp.startMillis).atZone(ZoneId.systemDefault()))
                                + "–" + HM.format(Instant.ofEpochMilli(sp.endMillis).atZone(ZoneId.systemDefault()))
                                + " · " + sp.type + " " + sp.steps + " 步"));
                hasAny = true;
            }
            float[] st = HealthPage.hourlySteps(day.get(Sample.STEPS));
            for (int i = 0; i < 24; i++) {
                stepsHour[i] = st[i];
                stepsMax = Math.max(stepsMax, st[i]);
            }
            if (day.steps() != null && day.steps() > 0) hasAny = true;
            float[] pr = HealthPage.hourlyAverage(day.get(Sample.PRESSURE));
            double best = -1, second = -1;
            int bi = -1, si = -1;
            for (int i = 0; i < 24; i++) {
                pressureHour[i] = pr[i];
                if (Float.isNaN(pr[i]) || pr[i] <= 0) continue;
                hasAny = true;
                if (pr[i] > best) { second = best; si = bi; best = pr[i]; bi = i; }
                else if (pr[i] > second) { second = pr[i]; si = i; }
            }
            for (int i = 0; i < 24; i++) {
                if (Float.isNaN(pressureHour[i])) continue;
                boolean peak = pressureHour[i] >= 60 || i == bi || i == si;
                if (pressureHour[i] < 40 && i != bi && i != si) peak = false;
                if (!peak) continue;
                peaks.add(i + 0.5f);
                points.add(new ScrubData.Point(i * 60f + 30f, pressureHour[i],
                        "压力峰值 " + Math.round(pressureHour[i]),
                        String.format(Locale.ROOT, "%02d:00–%02d:00 · 均值 %d 分", i, (i + 1) % 24,
                                Math.round(pressureHour[i]))));
            }
        }
        points.sort((a, b) -> Float.compare(a.minute, b.minute));
        invalidate();
        setContentDescription(hasAny ? "24 小时时间卷轴，可左右拖动查看事件" : "24 小时时间卷轴，暂无数据");
    }

    private float plotLeft() { return 22 * d; }
    private float plotRight() { return 8 * d; }
    private float plotTop() { return 6 * d; }
    private float plotBottom() { return 18 * d; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float left = plotLeft(), plotW = w - left - plotRight();
        float top = plotTop(), bottom = h - plotBottom();
        if (plotW <= 0 || bottom <= top) return;
        float bodyH = bottom - top;

        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(8.5f * sd);
        paint.setColor(Ui.TEXT3);
        paint.setTextAlign(Paint.Align.LEFT);
        float sleepY = top + bodyH * 0.10f;
        float actY = top + bodyH * 0.38f;
        float pressBase = top + bodyH * 0.92f;
        float pressH = bodyH * 0.34f;
        canvas.drawText("睡", 0, sleepY + 9 * d, paint);
        canvas.drawText("动", 0, actY + 9 * d, paint);
        canvas.drawText("压", 0, pressBase - 2 * d, paint);

        // vertical guide lines 00/06/12/18/24
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, d * 0.7f));
        paint.setColor(Ui.LINE);
        paint.setPathEffect(new android.graphics.DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        for (int i = 0; i < 5; i++) {
            float x = left + plotW * i / 4f;
            canvas.drawLine(x, top, x, bottom, paint);
        }
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);

        // sleep row track + blocks
        paint.setColor(Ui.CARD2);
        canvas.drawRoundRect(left, sleepY, left + plotW, sleepY + 13 * d, 6.5f * d, 6.5f * d, paint);
        paint.setColor(Ui.LINE);
        canvas.drawRoundRect(left, actY + 7 * d, left + plotW, actY + 9 * d, 1 * d, 1 * d, paint);

        canvas.save();
        canvas.clipRect(left, top, left + plotW, bottom);
        for (Sample s : sleep) {
            paint.setColor(sleepColor((int) s.value));
            float a = ChartMath.minuteOfDay(s.startMillis), b = ChartMath.minuteOfDay(s.endMillis);
            if (b >= a) {
                canvas.drawRect(left + a / 1440f * plotW, sleepY, left + Math.max(b, a + 4) / 1440f * plotW,
                        sleepY + 13 * d, paint);
            } else {
                canvas.drawRect(left + a / 1440f * plotW, sleepY, left + plotW, sleepY + 13 * d, paint);
                canvas.drawRect(left, sleepY, left + b / 1440f * plotW, sleepY + 13 * d, paint);
            }
        }
        // hourly steps bars (activity row)
        paint.setColor(HealthTokens.tint(HealthTokens.activity(), 0.55f));
        float slot = plotW / 24f;
        float barW = Math.max(1.5f * d, slot * 0.5f);
        for (int i = 0; i < 24; i++) {
            if (stepsHour[i] <= 0) continue;
            float vh = Math.max(1.5f * d, Math.min(1, stepsHour[i] / stepsMax) * 20 * d);
            float cx = left + slot * (i + 0.5f);
            canvas.drawRoundRect(cx - barW / 2f, actY + 8 * d - vh, cx + barW / 2f, actY + 8 * d,
                    1.5f * d, 1.5f * d, paint);
        }
        // sport blocks
        paint.setColor(HealthTokens.activity());
        for (DerivedMetrics.SportSession sp : sports) {
            float a = ChartMath.minuteOfDay(sp.startMillis), b = ChartMath.minuteOfDay(sp.endMillis);
            float x0 = left + Math.min(a, b) / 1440f * plotW;
            float x1 = left + Math.max(b, a + 5) / 1440f * plotW;
            canvas.drawRoundRect(x0, actY - 1 * d, Math.max(x0 + 4 * d, x1), actY + 4 * d, 2 * d, 2 * d, paint);
        }
        // pressure hourly bars, subtle; peaks highlighted
        for (int i = 0; i < 24; i++) {
            if (Float.isNaN(pressureHour[i]) || pressureHour[i] <= 0) continue;
            float vh = Math.max(1.5f * d, Math.min(1, pressureHour[i] / 100f) * pressH);
            float cx = left + slot * (i + 0.5f);
            boolean peak = peaks.contains(i + 0.5f);
            int color = HealthTokens.pressureTierColor(pressureHour[i]);
            paint.setColor(HealthTokens.tint(color, peak ? 0.95f : 0.35f));
            float bw = Math.max(2 * d, slot * (peak ? 0.56f : 0.40f));
            canvas.drawRoundRect(cx - bw / 2f, pressBase - vh, cx + bw / 2f, pressBase, 1.6f * d, 1.6f * d, paint);
        }
        // peak diamond markers
        for (float px : peaks) {
            float x = left + px / 24f * plotW;
            int idx = Math.max(0, Math.min(23, (int) px));
            float v = pressureHour[idx];
            if (Float.isNaN(v)) continue;
            float y = pressBase - Math.min(1, v / 100f) * pressH - 4 * d;
            drawDiamond(canvas, x, y, 3.6f * d, HealthTokens.pressureTierColor(v));
        }
        // cursor
        if (cursor != null) {
            float x = left + cursor.minute / 1440f * plotW;
            paint.setColor(HealthTokens.tint(Ui.PRIMARY, 0.75f));
            paint.setStrokeWidth(Math.max(1f, d));
            canvas.drawLine(x, top, x, bottom, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, top + bodyH * 0.5f, 4.5f * d, paint);
            paint.setColor(Ui.PRIMARY);
            canvas.drawCircle(x, top + bodyH * 0.5f, 2.8f * d, paint);
        }
        canvas.restore();

        // x labels
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9 * sd);
        paint.setColor(Ui.TEXT3);
        for (int i = 0; i < 5; i++) {
            float x = left + plotW * i / 4f;
            paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            canvas.drawText(ChartMath.X_LABELS[i], x, h - 3 * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
        if (!hasAny) {
            paint.setColor(Ui.TEXT3);
            paint.setTextSize(11 * sd);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("当日暂无记录，同步后显示时间卷轴", left + plotW / 2f, top + bodyH / 2f, paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawDiamond(Canvas canvas, float x, float y, float r, int color) {
        Path p = new Path();
        p.moveTo(x, y - r); p.lineTo(x + r, y); p.lineTo(x, y + r); p.lineTo(x - r, y); p.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(p, paint);
    }

    private static int sleepColor(int stage) {
        if (stage == 5) return HealthTokens.sleepAwake();
        if (stage == 4) return HealthTokens.sleepRem();
        if (stage == 3) return HealthTokens.sleepDeep();
        return HealthTokens.sleepLight();
    }

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        return points.isEmpty() ? null : ScrubData.nearest(points, minute);
    }

    @Override public void setScrubCursor(ScrubData.Point point) { cursor = point; invalidate(); }

    @Override public float scrubPlotLeft() { return plotLeft(); }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - plotLeft() - plotRight()); }

    @Override public float scrubPlotTop() { return 10 * d; }

    @Override public String scrubLabel() { return "时间卷轴"; }

    @Override public boolean scrubPersist() { return true; }

    @Override public int scrubColor() { return Ui.PRIMARY; }
}