package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 24 小时「时间卷轴」（v0.6.1）：同一 0–24h 轴上叠层——① 心率折线 + 渐变面积；② 压力小时柱（5 档色阶）；
 * ③ 睡眠阶段条；④ 步数小时柱；⑤ 今日关注时刻刻度。顶部图例按层有无数据灰显/隐藏，无数据层不绘制。
 * 横向拖动 = scrub：吸附最近数据点 → 光晕游标 + 时间胶囊气泡，松手保留游标；
 * {@link #setCursorMinute(int)} 供关注时刻定位，并回调 {@link Listener} 刷新「此刻快照」。
 * 未拖动时默认游标 = 当前时刻（过去日期取最后一个有数据时刻）；setData 后即回调一次默认快照。
 */
final class TimelineRibbonView extends View implements Scrubbable {
    interface Listener {
        void onMinuteChanged(int minute, String time, String snapshot);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path hrPath = new Path(), grid = new Path();
    private final float d, sd;
    private final List<float[]> hr = new ArrayList<>();
    private final float[] stressHour = new float[24];
    private final float[] stepsHour = new float[24];
    private final List<Sample> sleep = new ArrayList<>();
    private final List<TodayMoments.Moment> moments = new ArrayList<>();
    private final List<ScrubData.Point> anchors = new ArrayList<>();
    private double hrLo = 40, hrHi = 120;
    private double stressMax = 100, stepsMax = 1;
    private boolean hasSleep, hasStress, hasSteps, hasHr;
    private boolean isToday;
    private ScrubData.Point cursor;
    private Listener listener;
    private boolean suppressCallback;

    TimelineRibbonView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        ScrubHelper.install(this);
    }

    void setListener(Listener l) {
        this.listener = l;
        // 调用方可能先 setData 后 setListener：挂上监听时补一次默认快照回调。
        if (l != null && cursor != null) {
            int m = Math.round(cursor.minute);
            l.onMinuteChanged(m, ScrubData.fmtTime(m), snapshot(m));
        }
    }

    void setData(DayLog day, List<TodayMoments.Moment> momentsList) {
        hr.clear(); sleep.clear(); anchors.clear(); moments.clear();
        for (int i = 0; i < 24; i++) { stressHour[i] = Float.NaN; stepsHour[i] = 0; }
        hasHr = hasStress = hasSteps = hasSleep = false;
        isToday = day != null && day.date != null && day.date.equals(LocalDate.now());
        if (day != null && !day.empty()) {
            for (Sample s : day.get(Sample.HEART_RATE)) {
                float m = ChartMath.minuteOfDay(s.startMillis);
                if (m >= 0 && m <= 1440) { hr.add(new float[]{m, (float) s.value}); hasHr = true; }
            }
            hr.sort((a, b) -> Float.compare(a[0], b[0]));
            if (hasHr) {
                double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
                for (float[] p : hr) { min = Math.min(min, p[1]); max = Math.max(max, p[1]); }
                double[] ax = ChartMath.axis(min, max, 3);
                hrLo = ax[0]; hrHi = ax[1];
                for (float[] p : hr) anchors.add(new ScrubData.Point(p[0], p[1], "", null));
            }
            float[] stressBins = HealthPage.hourlyAverage(day.get(Sample.PRESSURE));
            stressMax = 100;
            for (int i = 0; i < 24 && i < stressBins.length; i++) {
                stressHour[i] = stressBins[i];
                if (!Float.isNaN(stressBins[i])) {
                    hasStress = true;
                    stressMax = Math.max(stressMax, stressBins[i]);
                    anchors.add(new ScrubData.Point(i * 60f + 30f, stressBins[i], "", null));
                }
            }
            float[] stepBins = HealthPage.hourlySteps(day.get(Sample.STEPS));
            for (int i = 0; i < 24 && i < stepBins.length; i++) {
                stepsHour[i] = stepBins[i];
                if (stepBins[i] > 0) {
                    hasSteps = true;
                    stepsMax = Math.max(stepsMax, stepBins[i]);
                    anchors.add(new ScrubData.Point(i * 60f + 30f, stepBins[i], "", null));
                }
            }
            for (Sample s : day.get(Sample.SLEEP)) {
                if (s.endMillis <= s.startMillis) continue;
                int stage = (int) s.value;
                if (stage < 2 || stage > 5) continue;
                sleep.add(s);
                hasSleep = true;
                float a = ChartMath.minuteOfDay(s.startMillis), b = ChartMath.minuteOfDay(s.endMillis);
                if (b < a) { anchors.add(new ScrubData.Point(a, stage, "", null)); anchors.add(new ScrubData.Point(0f, stage, "", null)); }
                else anchors.add(new ScrubData.Point((a + b) / 2f, stage, "", null));
            }
            sleep.sort(Comparator.comparingLong(s -> s.startMillis));
            if (momentsList != null) moments.addAll(momentsList);
        }
        anchors.sort((a, b) -> Float.compare(a.minute, b.minute));

        // 默认游标：今天取当前分钟，过去日期取最后一个有数据时刻；无数据取当天末尾。
        int m = defaultMinute();
        cursor = new ScrubData.Point(m, 0, snapshotShort(m), snapshot(m));
        setContentDescription(anchors.isEmpty() && moments.isEmpty()
                ? "24 小时时间卷轴，暂无数据" : "24 小时时间卷轴，可左右拖动查看此刻快照");
        invalidate();
        if (listener != null) listener.onMinuteChanged(m, ScrubData.fmtTime(m), snapshot(m));
    }

    List<TodayMoments.Moment> moments() { return moments; }

    private int defaultMinute() {
        if (isToday) return LocalTime.now().toSecondOfDay() / 60;
        if (!anchors.isEmpty()) return Math.round(anchors.get(anchors.size() - 1).minute);
        return 1439;
    }

    /** 关注时刻点按：游标跳到该分钟并通知快照刷新。 */
    void setCursorMinute(int minute) {
        int m = Math.max(0, Math.min(1439, minute));
        ScrubData.Point p = anchorNear(m);
        suppressCallback = false;
        cursor = p != null ? new ScrubData.Point(p.minute, p.value, snapshotShort(m), snapshot(m)) : null;
        invalidate();
        if (listener != null) listener.onMinuteChanged(m, ScrubData.fmtTime(m), snapshot(m));
    }

    private ScrubData.Point anchorNear(int minute) {
        if (anchors.isEmpty()) return null;
        ScrubData.Point best = null;
        float bestD = Float.MAX_VALUE;
        for (ScrubData.Point p : anchors) {
            float dd = Math.abs(p.minute - minute);
            if (dd < bestD) { bestD = dd; best = p; }
        }
        return best;
    }

    // ---- 快照 ----

    String snapshot(int minute) {
        List<String> parts = new ArrayList<>();
        if (hasHr) {
            Double v = meanNearHr(minute, 10);
            if (v != null) parts.add("心率 " + Math.round(v) + " bpm");
        }
        int hour = Math.max(0, Math.min(23, minute / 60));
        if (!Float.isNaN(stressHour[hour])) parts.add("压力 " + Math.round(stressHour[hour]));
        if (stepsHour[hour] > 0) parts.add("本小时步数 " + Math.round(stepsHour[hour]));
        String stage = sleepStageAt(minute);
        if (stage != null) parts.add(stage);
        if (parts.isEmpty()) return "该时段暂无记录";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) { if (i > 0) sb.append(" · "); sb.append(parts.get(i)); }
        return sb.toString();
    }

    private String snapshotShort(int minute) {
        List<String> parts = new ArrayList<>();
        if (hasHr) {
            Double v = meanNearHr(minute, 10);
            if (v != null) parts.add("心率 " + Math.round(v));
        }
        int hour = Math.max(0, Math.min(23, minute / 60));
        if (!Float.isNaN(stressHour[hour])) parts.add("压力 " + Math.round(stressHour[hour]));
        if (stepsHour[hour] > 0) parts.add("步数 " + Math.round(stepsHour[hour]) + "/时");
        if (parts.isEmpty()) parts.add("此刻");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size() && i < 2; i++) { if (i > 0) sb.append(" · "); sb.append(parts.get(i)); }
        return sb.toString();
    }

    private Double meanNearHr(int minute, int windowMin) {
        double sum = 0; int n = 0;
        for (float[] p : hr) if (Math.abs(p[0] - minute) <= windowMin) { sum += p[1]; n++; }
        return n == 0 ? null : sum / n;
    }

    private String sleepStageAt(int minute) {
        for (Sample s : sleep) {
            float a = ChartMath.minuteOfDay(s.startMillis), b = ChartMath.minuteOfDay(s.endMillis);
            boolean in = b >= a ? (minute >= a && minute <= b) : (minute >= a || minute <= b);
            if (in) return MetricDetailActivity.stage(s.value);
        }
        return null;
    }

    // ---- 绘制 ----

    private static int stageColor(int stage) {
        if (stage == 5) return Ui.SLEEP_AWAKE;
        if (stage == 4) return Ui.SLEEP_REM;
        if (stage == 2) return Ui.SLEEP_LIGHT;
        return Ui.SLEEP_DEEP;
    }

    private static int momentColor(int level) {
        switch (level) {
            case TodayMoments.ALERT: return Ui.DANGER;
            case TodayMoments.WARN: return Ui.WARNING;
            case TodayMoments.INFO: return Ui.INFO;
            default: return Ui.SUCCESS;
        }
    }

    /** 压力 5 档色阶：<16 / <28 / <40 / <50 / ≥50，由浅到深混入主色。 */
    static int stressTierColor(int value, int base) {
        int tier = value < 16 ? 1 : value < 28 ? 2 : value < 40 ? 3 : value < 50 ? 4 : 5;
        double[] alpha = {0, 0.30, 0.50, 0.70, 0.88, 1.0};
        return MonetPalette.blend(base, Ui.CARD, alpha[tier]);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float left = 26 * d, right = 8 * d, top = 6 * d, bottom = 18 * d;
        float plotW = w - left - right;
        if (plotW <= 0) return;

        // 图例行（顶部 14dp）；无数据层灰显，对应层不绘制。
        float legendH = 14 * d;
        float bodyTop = top + legendH;
        float bodyBottom = h - bottom;
        float bodyH = bodyBottom - bodyTop;
        if (bodyH <= 0) return;
        drawLegend(canvas, left, top, plotW);

        // 分层几何（比例对齐 v07 预览）：心率 / 压力 / 睡眠 / 步数。
        float hrTop = bodyTop + bodyH * 0.02f, hrBase = bodyTop + bodyH * 0.36f;
        float stTop = bodyTop + bodyH * 0.44f, stBase = bodyTop + bodyH * 0.62f;
        float slY = bodyTop + bodyH * 0.70f, slH = 7 * d;
        float stepTop = bodyTop + bodyH * 0.82f, stepBase = bodyBottom;

        // 纵向网格线 00/06/12/18/24。
        grid.reset();
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(Ui.LINE);
        paint.setStrokeWidth(Math.max(1f, d * 0.7f));
        paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
        for (int i = 0; i < 5; i++) {
            float x = left + plotW * i / 4f;
            grid.moveTo(x, hrTop - 2 * d); grid.lineTo(x, stepBase + 2 * d);
        }
        canvas.drawPath(grid, paint);
        paint.setPathEffect(null);

        // ③ 睡眠阶段条（单轨，底色 track + 色段）。
        if (hasSleep) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.LINE);
            canvas.drawRoundRect(left, slY, left + plotW, slY + slH, slH / 2f, slH / 2f, paint);
            canvas.save();
            RectF clip = new RectF(left, slY, left + plotW, slY + slH);
            canvas.clipRect(clip);
            for (Sample s : sleep) {
                float a = ChartMath.minuteOfDay(s.startMillis), b = ChartMath.minuteOfDay(s.endMillis);
                paint.setColor(stageColor((int) s.value));
                if (b >= a) {
                    canvas.drawRect(left + a / 1440f * plotW, slY, left + Math.max(b, a + 6) / 1440f * plotW, slY + slH, paint);
                } else {
                    canvas.drawRect(left, slY, left + b / 1440f * plotW, slY + slH, paint);
                    canvas.drawRect(left + a / 1440f * plotW, slY, left + plotW, slY + slH, paint);
                }
            }
            canvas.restore();
        }

        // ② 压力小时柱（5 档色阶，贴近底部）。
        if (hasStress) {
            float slot = plotW / 24f;
            float barW = Math.max(2 * d, slot * 0.54f);
            for (int i = 0; i < 24; i++) {
                if (Float.isNaN(stressHour[i]) || stressHour[i] <= 0) continue;
                float vh = (float) Math.min(1, stressHour[i] / stressMax) * (stBase - stTop);
                float cx = left + slot * (i + 0.5f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(stressTierColor((int) stressHour[i], Ui.CHART_PRESSURE));
                canvas.drawRoundRect(cx - barW / 2f, stBase - vh, cx + barW / 2f, stBase, 1.6f * d, 1.6f * d, paint);
            }
        }

        // ④ 步数小时柱。
        if (hasSteps) {
            float slot = plotW / 24f;
            float barW = Math.max(2 * d, slot * 0.56f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(MonetPalette.alpha(Ui.RING_STEPS, 0.90f));
            for (int i = 0; i < 24; i++) {
                if (stepsHour[i] <= 0) continue;
                float vh = (float) Math.min(1, stepsHour[i] / stepsMax) * (stepBase - stepTop);
                float cx = left + slot * (i + 0.5f);
                canvas.drawRoundRect(cx - barW / 2f, stepBase - vh, cx + barW / 2f, stepBase, 1.6f * d, 1.6f * d, paint);
            }
        }

        // ① 心率折线 + 渐变面积（全程连续连线）。
        if (hasHr) {
            hrPath.reset();
            for (int i = 0; i < hr.size(); i++) {
                float x = left + hr.get(i)[0] / 1440f * plotW;
                float y = hrY(hr.get(i)[1], hrTop, hrBase - hrTop);
                if (i == 0) hrPath.moveTo(x, y); else hrPath.lineTo(x, y);
            }
            if (hr.size() > 1) {
                Path area = new Path(hrPath);
                area.lineTo(left + hr.get(hr.size() - 1)[0] / 1440f * plotW, hrBase);
                area.lineTo(left + hr.get(0)[0] / 1440f * plotW, hrBase);
                area.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new LinearGradient(0, hrTop, 0, hrBase,
                        MonetPalette.alpha(Ui.CHART_HEART, 0.32f), MonetPalette.alpha(Ui.CHART_HEART, 0.02f), Shader.TileMode.CLAMP));
                canvas.drawPath(area, paint);
                paint.setShader(null);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(Ui.CHART_HEART);
            paint.setStrokeWidth(1.8f * d);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            canvas.drawPath(hrPath, paint);
        }

        // ⑤ 关注时刻刻度（竖线 + 顶圆点，按类型色）。
        for (TodayMoments.Moment m : moments) {
            float x = left + m.minuteOfDay / 1440f * plotW;
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(momentColor(m.level));
            paint.setStrokeWidth(Math.max(1f, d));
            canvas.drawLine(x, bodyTop, x, stepBase, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(x, bodyTop + 3 * d, 3 * d, paint);
            paint.setColor(Ui.CARD);
            canvas.drawCircle(x, bodyTop + 3 * d, 1.1f * d, paint);
        }

        // 游标：光晕竖线 + 各层圆点。
        if (cursor != null) {
            float x = left + cursor.minute / 1440f * plotW;
            float glow = 9 * d;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(x - glow, 0, x + glow, 0,
                    MonetPalette.alpha(Ui.PRIMARY, 0f), MonetPalette.alpha(Ui.PRIMARY, 0.30f), Shader.TileMode.CLAMP));
            canvas.drawRect(x - glow, bodyTop, x, stepBase, paint);
            paint.setShader(new LinearGradient(x, 0, x + glow, 0,
                    MonetPalette.alpha(Ui.PRIMARY, 0.30f), MonetPalette.alpha(Ui.PRIMARY, 0f), Shader.TileMode.CLAMP));
            canvas.drawRect(x, bodyTop, x + glow, stepBase, paint);
            paint.setShader(null);
            paint.setColor(Ui.PRIMARY);
            canvas.drawRoundRect(x - 1 * d, bodyTop, x + 1 * d, stepBase, 1 * d, 1 * d, paint);
            if (hasHr) {
                Double v = meanNearHr(Math.round(cursor.minute), 10);
                if (v != null && v >= hrLo && v <= hrHi) {
                    float cy = hrY(v, hrTop, hrBase - hrTop);
                    paint.setColor(Ui.CARD);
                    canvas.drawCircle(x, cy, 5.4f * d, paint);
                    paint.setColor(Ui.CHART_HEART);
                    canvas.drawCircle(x, cy, 3.6f * d, paint);
                }
            }
            int hour = Math.max(0, Math.min(23, Math.round(cursor.minute) / 60));
            if (hasStress && !Float.isNaN(stressHour[hour]) && stressHour[hour] > 0) {
                float vh = (float) Math.min(1, stressHour[hour] / stressMax) * (stBase - stTop);
                paint.setColor(Ui.CARD);
                canvas.drawCircle(x, stBase - vh, 4 * d, paint);
                paint.setColor(Ui.CHART_PRESSURE);
                canvas.drawCircle(x, stBase - vh, 2.6f * d, paint);
            }
            if (hasSteps && stepsHour[hour] > 0) {
                float vh = (float) Math.min(1, stepsHour[hour] / stepsMax) * (stepBase - stepTop);
                paint.setColor(Ui.CARD);
                canvas.drawCircle(x, stepBase - vh, 4 * d, paint);
                paint.setColor(Ui.RING_STEPS);
                canvas.drawCircle(x, stepBase - vh, 2.6f * d, paint);
            }
        }

        // 横轴刻度标签。
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9.5f * sd);
        for (int i = 0; i < 5; i++) {
            float x = left + plotW * i / 4f;
            paint.setColor(Ui.TEXT3);
            paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            canvas.drawText(ChartMath.X_LABELS[i], x, h - 3 * d, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);

        if (anchors.isEmpty() && moments.isEmpty()) {
            paint.setColor(Ui.TEXT3);
            paint.setTextSize(11 * sd);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("今日暂无数据，同步戒指后显示时间卷轴", left + plotW / 2f, bodyTop + bodyH / 2f, paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawLegend(Canvas canvas, float left, float top, float plotW) {
        String[] labels = {"心率", "压力", "步数", "睡眠", "关注"};
        int[] colors = {Ui.CHART_HEART, Ui.CHART_PRESSURE, Ui.RING_STEPS, Ui.SLEEP_REM, Ui.PRIMARY};
        boolean[] present = {hasHr, hasStress, hasSteps, hasSleep, !moments.isEmpty()};
        paint.setTextSize(9.5f * sd);
        float x = left;
        for (int i = 0; i < labels.length; i++) {
            int alpha = present[i] ? 255 : 90;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(MonetPalette.alpha(colors[i], alpha / 255f));
            canvas.drawCircle(x + 3.5f * d, top + 6.5f * d, 3.5f * d, paint);
            paint.setColor(MonetPalette.alpha(Ui.TEXT2, alpha / 255f));
            paint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(labels[i], x + 9f * d, top + 9.5f * d, paint);
            x += 9f * d + paint.measureText(labels[i]) + 10f * d;
        }
    }

    private float hrY(double v, float top, float h) {
        double span = hrHi - hrLo;
        if (span <= 0) return top + h / 2f;
        return top + h * (float) (1 - (v - hrLo) / span);
    }

    // ---- Scrubbable ----

    @Override public ScrubData.Point scrubbedNearest(float minute) {
        if (anchors.isEmpty()) return null;
        ScrubData.Point a = ScrubData.nearest(anchors, minute);
        int m = Math.round(a.minute);
        m = Math.max(0, Math.min(1439, m));
        return new ScrubData.Point(m, a.value, snapshotShort(m), snapshot(m));
    }

    @Override public void setScrubCursor(ScrubData.Point point) {
        cursor = point;
        invalidate();
        if (point != null && listener != null && !suppressCallback) {
            int m = Math.round(point.minute);
            listener.onMinuteChanged(m, ScrubData.fmtTime(point.minute), snapshot(m));
        }
    }

    @Override public String scrubSnapshot(ScrubData.Point point) { return point.detail; }

    @Override public float scrubPlotLeft() { return 26 * d; }

    @Override public float scrubPlotWidth() { return Math.max(0, getWidth() - 26 * d - 8 * d); }

    @Override public float scrubPlotTop() { return 30 * d; }

    @Override public String scrubLabel() { return "此刻"; }

    @Override public boolean scrubPersist() { return true; }

    @Override public int scrubColor() { return Ui.PRIMARY; }

    /** 某个时刻的显示文本，供快照卡使用。 */
    static String timeOf(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", Math.max(0, Math.min(1439, minute)) / 60, Math.max(0, Math.min(1439, minute)) % 60);
    }
}
