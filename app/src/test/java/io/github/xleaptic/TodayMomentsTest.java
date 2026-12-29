package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * TodayMoments（今日关注时刻）单测：六条规则触发、时间排序、上限 6、按指标过滤、空态与无触发空列表。
 */
public class TodayMomentsTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 3);
    private static final long T0 = DAY.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    private static final long M = 60_000L, H = 3_600_000L;

    private static TodayScore.Result scoreFor(DayLog today, List<DayLog> history) {
        return TodayScore.compute(TodayScore.inputFor(today, history));
    }

    private static List<String> ids(List<TodayMoments.Moment> list) {
        List<String> out = new ArrayList<>();
        for (TodayMoments.Moment m : list) out.add(m.id);
        return out;
    }

    /** 触发全部 6 条规则的一天。 */
    private static DayLog busyDay() {
        List<Sample> list = new ArrayList<>();
        // 睡眠 02:00–07:00（5h，深睡）→ 睡眠不足 @07:00（420）
        list.add(new Sample(Sample.SLEEP, T0 + 2 * H, T0 + 7 * H, 3, DAY));
        // 血氧：03:00 92%（最低）→ alert @03:00（180）；04:00 96%
        list.add(new Sample(Sample.SPO2, T0 + 3 * H, T0 + 3 * H, 92));
        list.add(new Sample(Sample.SPO2, T0 + 4 * H, T0 +4 * H, 96));
        // 压力：14:00 75（峰值）→ warn @14:00（840）；14:30 40
        list.add(new Sample(Sample.PRESSURE, T0 + 14 * H, T0 + 14 * H, 75));
        list.add(new Sample(Sample.PRESSURE, T0 + 14 * H + 30 * M, T0 + 14 * H + 30 * M, 40));
        // HRV：05:00 40ms，基线 60 → < 48 → warn @05:00（300）
        list.add(new Sample(Sample.HRV, T0 + 5 * H, T0 + 5 * H, 40));
        // 心率：16:30 120 bpm → info @16:30（990）；09:00 70
        list.add(new Sample(Sample.HEART_RATE, T0 + 9 * H, T0 + 9 * H, 70));
        list.add(new Sample(Sample.HEART_RATE, T0 + 16 * H + 30 * M, T0 + 16 * H + 30 * M, 120));
        // 步数：08:00–08:15 3000；18:00–18:15 2500 → 累计 5500 首次达标 @18:15（1095）
        list.add(new Sample(Sample.STEPS, T0 + 8 * H, T0 + 8 * H + 15 * M, 3000));
        list.add(new Sample(Sample.STEPS, T0 + 18 * H, T0 + 18 * H + 15 * M, 2500));
        return new DayLog(DAY, list);
    }

    private static DayLog historyHrv60() {
        long t = DAY.minusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        return new DayLog(DAY.minusDays(1), Collections.singletonList(new Sample(Sample.HRV, t + 3 * H, t + 3 * H, 60)));
    }

    @Test public void allSixRulesFireSortedByTime() {
        DayLog today = busyDay();
        TodayScore.Result score = scoreFor(today, Collections.singletonList(historyHrv60()));
        List<TodayMoments.Moment> moments = TodayMoments.compute(today, score);
        assertEquals(6, moments.size());
        assertEquals(Arrays.asList("spo2_low", "hrv_low", "sleep_short", "stress_peak", "hr_peak", "steps_goal"), ids(moments));
        // 按分钟升序
        for (int i = 1; i < moments.size(); i++) {
            assertTrue(moments.get(i - 1).minuteOfDay <= moments.get(i).minuteOfDay);
        }
        TodayMoments.Moment spo2 = moments.get(0);
        assertEquals(180, spo2.minuteOfDay);
        assertEquals("03:00", spo2.time());
        assertEquals("血氧偏低", spo2.title);
        assertEquals("最低 92%", spo2.detail);
        assertEquals(TodayMoments.ALERT, spo2.level);
        assertEquals(HealthMetrics.SPO2, spo2.metricId);

        TodayMoments.Moment hrv = moments.get(1);
        assertEquals(300, hrv.minuteOfDay);
        assertEquals("HRV 低于基线", hrv.title);
        assertEquals("40 ms · 基线 60 ms", hrv.detail);
        assertEquals(TodayMoments.WARN, hrv.level);

        TodayMoments.Moment sleep = moments.get(2);
        assertEquals(420, sleep.minuteOfDay);
        assertEquals("睡眠不足", sleep.title);
        assertEquals("昨夜 5h00m", sleep.detail);
        assertEquals(HealthMetrics.SLEEP, sleep.metricId);

        TodayMoments.Moment stress = moments.get(3);
        assertEquals(840, stress.minuteOfDay);
        assertEquals("压力偏高", stress.title);
        assertEquals("峰值 75", stress.detail);

        TodayMoments.Moment hr = moments.get(4);
        assertEquals(990, hr.minuteOfDay);
        assertEquals("心率峰值", hr.title);
        assertEquals("最高 120 bpm", hr.detail);
        assertEquals(TodayMoments.INFO, hr.level);
        assertEquals(HealthMetrics.HEART_RATE, hr.metricId);

        TodayMoments.Moment steps = moments.get(5);
        assertEquals(1095, steps.minuteOfDay);
        assertEquals("18:15", steps.time());
        assertEquals("步数达标", steps.title);
        assertEquals("5500 / 5000 步", steps.detail);
        assertEquals(TodayMoments.OK, steps.level);
        assertEquals(HealthMetrics.STEPS, steps.metricId);
    }

    @Test public void withoutHrvBaselineTheHrvRuleDoesNotFire() {
        DayLog today = busyDay();
        TodayScore.Result score = scoreFor(today, Collections.emptyList());
        List<TodayMoments.Moment> moments = TodayMoments.compute(today, score);
        assertEquals(Arrays.asList("spo2_low", "sleep_short", "stress_peak", "hr_peak", "steps_goal"), ids(moments));
        assertFalse(ids(moments).contains("hrv_low"));
    }

    @Test public void calmDayWithoutTriggersProducesEmptyList() {
        // 心率 70、血氧 97、压力 30、睡眠 8h、步数 2000（未达标）→ 无触发
        DayLog calm = new DayLog(DAY, Arrays.asList(
                new Sample(Sample.SLEEP, T0, T0 + 8 * H, 3, DAY),
                new Sample(Sample.SPO2, T0 + 2 * H, T0 + 2 * H, 97),
                new Sample(Sample.PRESSURE, T0 + 10 * H, T0 + 10 * H, 30),
                new Sample(Sample.HEART_RATE, T0 + 10 * H, T0 + 10 * H, 70),
                new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 15 * M, 2000)));
        List<TodayMoments.Moment> moments = TodayMoments.compute(calm, scoreFor(calm, null));
        assertTrue(moments.isEmpty());
    }

    @Test public void emptyOrNullDayProducesNoMoments() {
        assertTrue(TodayMoments.compute(null, null).isEmpty());
        assertTrue(TodayMoments.compute(new DayLog(DAY, Collections.emptyList()), null).isEmpty());
    }

    @Test public void stepsGoalFallbackUsesDailyTotalAt2000() {
        // 只有当日总步数（无分时桶）且 ≥5000 → 回退到 20:00（1200）
        DayLog total = new DayLog(DAY, Collections.singletonList(new Sample(Sample.STEPS_TOTAL, 0, 90_000, 6000)));
        List<TodayMoments.Moment> moments = TodayMoments.compute(total, null);
        assertEquals(1, moments.size());
        assertEquals("steps_goal", moments.get(0).id);
        assertEquals(1200, moments.get(0).minuteOfDay);
        assertEquals("20:00", moments.get(0).time());
        assertEquals("6000 / 5000 步", moments.get(0).detail);
    }

    @Test public void stepsBelowTargetDoesNotFire() {
        DayLog total = new DayLog(DAY, Collections.singletonList(new Sample(Sample.STEPS_TOTAL, 0, 90_000, 4999)));
        assertTrue(TodayMoments.compute(total, null).isEmpty());
    }

    @Test public void spo2Boundary94IsNotAlert() {
        DayLog d = new DayLog(DAY, Collections.singletonList(new Sample(Sample.SPO2, T0 + 3 * H, T0 + 3 * H, 94)));
        assertTrue(TodayMoments.compute(d, null).isEmpty());
        DayLog low = new DayLog(DAY, Collections.singletonList(new Sample(Sample.SPO2, T0 + 3 * H, T0 + 3 * H, 93.9)));
        assertEquals(1, TodayMoments.compute(low, null).size());
    }

    @Test public void stressBoundary60AndHeartRateBoundary100() {
        DayLog stress59 = new DayLog(DAY, Collections.singletonList(new Sample(Sample.PRESSURE, T0 + 10 * H, T0 + 10 * H, 59)));
        assertTrue(TodayMoments.compute(stress59, null).isEmpty());
        DayLog stress60 = new DayLog(DAY, Collections.singletonList(new Sample(Sample.PRESSURE, T0 + 10 * H, T0 + 10 * H, 60)));
        assertEquals("stress_peak", TodayMoments.compute(stress60, null).get(0).id);
        DayLog hr99 = new DayLog(DAY, Collections.singletonList(new Sample(Sample.HEART_RATE, T0 + 10 * H, T0 + 10 * H, 99)));
        assertTrue(TodayMoments.compute(hr99, null).isEmpty());
        DayLog hr100 = new DayLog(DAY, Collections.singletonList(new Sample(Sample.HEART_RATE, T0 + 10 * H, T0 + 10 * H, 100)));
        assertEquals("hr_peak", TodayMoments.compute(hr100, null).get(0).id);
    }

    @Test public void sleepBoundarySixHoursDoesNotFire() {
        DayLog six = new DayLog(DAY, Collections.singletonList(new Sample(Sample.SLEEP, T0, T0 + 6 * H, 3, DAY)));
        assertTrue(TodayMoments.compute(six, null).isEmpty());
        DayLog five59 = new DayLog(DAY, Collections.singletonList(new Sample(Sample.SLEEP, T0, T0 + 6 * H - 60_000L, 3, DAY)));
        List<TodayMoments.Moment> m = TodayMoments.compute(five59, null);
        assertEquals(1, m.size());
        assertEquals("sleep_short", m.get(0).id);
    }

    @Test public void forMetricFiltersByMetricId() {
        DayLog today = busyDay();
        List<TodayMoments.Moment> all = TodayMoments.compute(today, scoreFor(today, Collections.singletonList(historyHrv60())));
        assertEquals(1, TodayMoments.forMetric(all, HealthMetrics.SPO2).size());
        assertEquals("spo2_low", TodayMoments.forMetric(all, HealthMetrics.SPO2).get(0).id);
        assertEquals("stress_peak", TodayMoments.forMetric(all, HealthMetrics.PRESSURE).get(0).id);
        assertEquals("hrv_low", TodayMoments.forMetric(all, HealthMetrics.HRV).get(0).id);
        assertEquals("sleep_short", TodayMoments.forMetric(all, HealthMetrics.SLEEP).get(0).id);
        assertEquals("hr_peak", TodayMoments.forMetric(all, HealthMetrics.HEART_RATE).get(0).id);
        // 步数指标同时包含 steps_goal（通用规则按 STEPS 过滤也能拿到）
        List<TodayMoments.Moment> stepMoments = TodayMoments.forMetric(all, HealthMetrics.STEPS);
        assertEquals(1, stepMoments.size());
        assertEquals("steps_goal", stepMoments.get(0).id);
        assertTrue(TodayMoments.forMetric(all, HealthMetrics.EMOTION).isEmpty());
        assertTrue(TodayMoments.forMetric(all, "unknown").isEmpty());
        assertTrue(TodayMoments.forMetric(null, HealthMetrics.SPO2).isEmpty());
        assertTrue(TodayMoments.forMetric(all, null).isEmpty());
    }

    @Test public void levelLabelsAndMaxCap() {
        assertEquals("达成", TodayMoments.levelLabel(TodayMoments.OK));
        assertEquals("记录", TodayMoments.levelLabel(TodayMoments.INFO));
        assertEquals("注意", TodayMoments.levelLabel(TodayMoments.WARN));
        assertEquals("提醒", TodayMoments.levelLabel(TodayMoments.ALERT));
        DayLog today = busyDay();
        List<TodayMoments.Moment> all = TodayMoments.compute(today, scoreFor(today, Collections.singletonList(historyHrv60())));
        assertTrue(all.size() <= TodayMoments.MAX);
        assertEquals(6, TodayMoments.MAX);
    }
}