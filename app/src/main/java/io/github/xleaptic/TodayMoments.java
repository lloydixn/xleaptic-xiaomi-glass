package io.github.xleaptic;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 今日关注时刻（v0.6）：从当日已同步的本地记录中挑出值得回看的时刻，全部有据可查，不造数据。
 * 规则（按实际数据触发，最多 6 条，按时间排序）：
 * <ul>
 *   <li>血氧最低 &lt; 94% → alert「血氧偏低」；</li>
 *   <li>压力样本峰值 ≥ 60（或小时均值 ≥ 60）→ warn「压力偏高」；</li>
 *   <li>HRV 均值 &lt; 基线 80%（有基线）→ warn「HRV 低于基线」；</li>
 *   <li>睡眠 &lt; 6h → warn「睡眠不足」；</li>
 *   <li>心率最高 ≥ 100 bpm → info「心率峰值」；</li>
 *   <li>累计步数达到 5000 → ok「步数达标」；</li>
 *   <li>没有触发任何规则但当日有数据 → 空列表（界面显示「今日暂无需要关注的时刻」）。</li>
 * </ul>
 * 每条带 minuteOfDay（0–1439），供时间卷轴/详情图定位游标。
 */
final class TodayMoments {
    static final int OK = 0, INFO = 1, WARN = 2, ALERT = 3;
    static final int MAX = 6;
    static final int STEPS_TARGET = 5000;

    private TodayMoments() {}

    static final class Moment {
        final String id, title, detail, metricId;
        final int minuteOfDay, level;

        Moment(String id, String title, String detail, int minuteOfDay, int level, String metricId) {
            this.id = id;
            this.title = title;
            this.detail = detail;
            this.minuteOfDay = minuteOfDay;
            this.level = level;
            this.metricId = metricId;
        }

        String time() { return String.format(Locale.ROOT, "%02d:%02d", minuteOfDay / 60, minuteOfDay % 60); }
    }

    static String levelLabel(int level) {
        switch (level) {
            case ALERT: return "提醒";
            case WARN: return "注意";
            case INFO: return "记录";
            default: return "达成";
        }
    }

    static List<Moment> compute(DayLog today, TodayScore.Result score) {
        List<Moment> out = new ArrayList<>();
        if (today == null || today.empty()) return out;
        TodayScore.Input in = TodayScore.inputFor(today, null);

        // 1) 血氧最低
        Sample lowSpo2 = null;
        for (Sample s : today.get(Sample.SPO2)) if (lowSpo2 == null || s.value < lowSpo2.value) lowSpo2 = s;
        if (lowSpo2 != null && lowSpo2.value < 94) {
            out.add(new Moment("spo2_low", "血氧偏低", "最低 " + TodayScore.fmt(lowSpo2.value) + "%", minute(lowSpo2.startMillis), ALERT, HealthMetrics.SPO2));
        }
        // 2) 压力峰值
        Sample peakStress = null;
        for (Sample s : today.get(Sample.PRESSURE)) if (peakStress == null || s.value > peakStress.value) peakStress = s;
        if (peakStress != null && peakStress.value >= 60) {
            out.add(new Moment("stress_peak", "压力偏高", "峰值 " + Math.round(peakStress.value), minute(peakStress.startMillis), WARN, HealthMetrics.PRESSURE));
        }
        // 3) HRV 低于基线
        Double hrv = in.hrv;
        Double hrvBase = score == null ? null : baselineOf(score, "hrv");
        if (hrv != null && hrvBase != null && hrvBase > 0 && hrv < hrvBase * 0.8) {
            List<Sample> list = today.get(Sample.HRV);
            int m = list.isEmpty() ? 12 * 60 : minute(list.get(list.size() - 1).startMillis);
            out.add(new Moment("hrv_low", "HRV 低于基线", TodayScore.fmt(hrv) + " ms · 基线 " + TodayScore.fmt(hrvBase) + " ms", m, WARN, HealthMetrics.HRV));
        }
        // 4) 睡眠不足
        List<Sample> sleep = today.get(Sample.SLEEP);
        Long sleepSec = today.sleepingSeconds();
        if (sleepSec != null && sleepSec < 6 * 3600L && !sleep.isEmpty()) {
            int m = minute(sleep.get(sleep.size() - 1).endMillis);
            out.add(new Moment("sleep_short", "睡眠不足", "昨夜 " + TodayScore.hm(sleepSec / 60.0), m, WARN, HealthMetrics.SLEEP));
        }
        // 5) 心率峰值
        Sample peakHr = null;
        for (Sample s : today.get(Sample.HEART_RATE)) if (peakHr == null || s.value > peakHr.value) peakHr = s;
        if (peakHr != null && peakHr.value >= 100) {
            out.add(new Moment("hr_peak", "心率峰值", "最高 " + Math.round(peakHr.value) + " bpm", minute(peakHr.startMillis), INFO, HealthMetrics.HEART_RATE));
        }
        // 6) 步数达标（累计首次达到 5000 的时刻）
        List<Sample> steps = today.get(Sample.STEPS);
        long acc = 0;
        boolean reached = false;
        for (Sample s : steps) {
            acc += Math.round(s.value);
            if (acc >= STEPS_TARGET) {
                out.add(new Moment("steps_goal", "步数达标", acc + " / " + STEPS_TARGET + " 步", minute(s.endMillis > s.startMillis ? s.endMillis : s.startMillis), OK, HealthMetrics.STEPS));
                reached = true;
                break;
            }
        }
        if (!reached) {
            Long total = today.steps();
            if (total != null && total >= STEPS_TARGET) {
                out.add(new Moment("steps_goal", "步数达标", total + " / " + STEPS_TARGET + " 步", 20 * 60, OK, HealthMetrics.STEPS));
            }
        }
        out.sort(Comparator.comparingInt(m -> m.minuteOfDay));
        return out.size() > MAX ? new ArrayList<>(out.subList(0, MAX)) : out;
    }

    /** 取总分结果里某项的基线数值（解析失败返回 null）。 */
    private static Double baselineOf(TodayScore.Result score, String id) {
        for (TodayScore.Factor f : score.factors) {
            if (!f.id.equals(id)) continue;
            try {
                return Double.parseDouble(f.baseline.replace(" ms", "").replace(",", "").trim());
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    /** 只保留与某指标相关的关注时刻（详情页用）。 */
    static List<Moment> forMetric(List<Moment> all, String metricId) {
        List<Moment> out = new ArrayList<>();
        if (all == null || metricId == null) return out;
        for (Moment m : all) {
            if (metricId.equals(m.metricId)) out.add(m);
            else if (HealthMetrics.STEPS.equals(metricId) && ("steps_goal".equals(m.id))) out.add(m);
        }
        return out;
    }

    private static int minute(long millis) {
        int sec = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalTime().toSecondOfDay();
        return Math.max(0, Math.min(1439, sec / 60));
    }

    static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
}