package io.github.xleaptic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.xleaptic.protocol.Sample;

/** v0.7 健康模块纯逻辑：基线/趋势/睡眠统计/洞察文案（不依赖 Android 运行时）。 */
public class HealthInsightTest {
    private static final LocalDate D = LocalDate.of(2026, 12, 20);
    private static final ZoneId Z = ZoneId.systemDefault();

    private static long at(LocalDate day, int hour, int minute) {
        return day.atStartOfDay(Z).toInstant().toEpochMilli() + hour * 3_600_000L + minute * 60_000L;
    }

    private static Sample s(String metric, long start, long end, double value) {
        return new Sample(metric, start, end, value, D);
    }

    private static DayLog day(LocalDate date, Sample... samples) {
        return new DayLog(date, Arrays.asList(samples));
    }

    @Test public void dailyValueSkipsInvalidZeroReadings() {
        long t = at(D, 8, 0);
        DayLog hrv = day(D,
                s(Sample.HRV, t, t + 60_000, 0),
                s(Sample.HRV, t + 60_000, t + 120_000, 40),
                s(Sample.HRV, t + 120_000, t + 180_000, 50));
        assertEquals(45.0, HealthInsight.dailyValue(hrv, HealthMetrics.HRV), 1e-6);

        DayLog zeroOnly = day(D, s(Sample.HRV, t, t + 60_000, 0));
        assertNull(HealthInsight.dailyValue(zeroOnly, HealthMetrics.HRV));

        DayLog hr = day(D,
                s(Sample.HEART_RATE, t, t + 60_000, 0),
                s(Sample.HEART_RATE, t + 60_000, t + 120_000, 66),
                s(Sample.HEART_RATE, t + 120_000, t + 180_000, 74));
        assertEquals(70.0, HealthInsight.dailyValue(hr, HealthMetrics.HEART_RATE), 1e-6);

        DayLog empty = day(D);
        assertNull(HealthInsight.dailyValue(empty, HealthMetrics.HEART_RATE));
        assertNull(HealthInsight.dailyValue(null, HealthMetrics.SLEEP));
    }

    @Test public void baselineAveragesHistoryAndIgnoresEmptyDays() {
        long t = at(D, 9, 0);
        DayLog d1 = day(D.minusDays(2), s(Sample.HEART_RATE, t, t + 60_000, 60));
        DayLog d2 = day(D.minusDays(1), s(Sample.HEART_RATE, t, t + 60_000, 70));
        DayLog d3 = day(D);
        Double baseline = HealthInsight.baseline(Arrays.asList(d1, d2, d3), HealthMetrics.HEART_RATE);
        assertNotNull(baseline);
        assertEquals(65.0, baseline, 1e-6);
        assertNull(HealthInsight.baseline(Collections.emptyList(), HealthMetrics.HEART_RATE));
    }

    @Test public void collectedDaysAndProgressText() {
        long t = at(D, 8, 0);
        List<DayLog> days = new ArrayList<>();
        days.add(day(D, s(Sample.HEART_RATE, t, t + 60_000, 62)));
        days.add(day(D.minusDays(1)));
        days.add(day(D.minusDays(2), s(Sample.HEART_RATE, t, t + 60_000, 64)));
        days.add(null);
        days.add(day(D.minusDays(4), s(Sample.HEART_RATE, t, t + 60_000, 66)));
        assertEquals(3, HealthInsight.collectedDays(days, HealthMetrics.HEART_RATE, 7));
        assertEquals(0, HealthInsight.collectedDays(null, HealthMetrics.HEART_RATE, 7));
        assertEquals("基线收集中 · 已收集 3/7 天", HealthInsight.progressText(3));
        assertEquals("基线收集中 · 已收集 7/7 天", HealthInsight.progressText(9));
        assertEquals("基线收集中 · 已收集 0/7 天", HealthInsight.progressText(-1));
    }

    @Test public void trendAndDeltaTextCoverAllMetricSemantics() {
        HealthInsight.Trend tempHigh = HealthInsight.trend(HealthMetrics.TEMPERATURE, 36.9, 36.5);
        assertEquals("↑", tempHigh.arrow);
        assertEquals("偏高", tempHigh.word);
        assertEquals(HealthTokens.TONE_WARN, tempHigh.tone);
        assertEquals("+0.4°C", HealthInsight.deltaText(HealthMetrics.TEMPERATURE, 0.4));
        assertEquals("−0.4°C", HealthInsight.deltaText(HealthMetrics.TEMPERATURE, -0.4));

        HealthInsight.Trend hrvLow = HealthInsight.trend(HealthMetrics.HRV, 30.0, 45.0);
        assertEquals("↓", hrvLow.arrow);
        assertEquals("低于基线", hrvLow.word);
        assertEquals(HealthTokens.TONE_WARN, hrvLow.tone);

        HealthInsight.Trend noBaseline = HealthInsight.trend(HealthMetrics.PRESSURE, 40.0, null);
        assertEquals("基线收集中", noBaseline.word);
        assertNull(noBaseline.baseline);
        assertEquals(HealthTokens.TONE_NEUTRAL, noBaseline.tone);

        HealthInsight.Trend spo2Normal = HealthInsight.trend(HealthMetrics.SPO2, 97.0, null);
        assertEquals("正常", spo2Normal.word);
        assertEquals(HealthTokens.TONE_GOOD, spo2Normal.tone);

        HealthInsight.Trend noValue = HealthInsight.trend(HealthMetrics.SLEEP, null, 480.0);
        assertFalse(noValue.hasData);
        assertEquals("暂无数据", noValue.word);
    }

    @Test public void sleepStatsComputesStagesLatencyAwakeningsAndEfficiency() {
        long t0 = at(D.minusDays(1), 22, 0);
        List<Sample> samples = Arrays.asList(
                s(Sample.SLEEP, t0, t0 + 5 * 60_000L, 5),                 // 22:00-22:05 清醒
                s(Sample.SLEEP, t0 + 5 * 60_000L, t0 + 35 * 60_000L, 2),  // 22:05-22:35 浅睡 30m
                s(Sample.SLEEP, t0 + 35 * 60_000L, t0 + 45 * 60_000L, 5), // 22:35-22:45 清醒 10m
                s(Sample.SLEEP, t0 + 45 * 60_000L, t0 + 105 * 60_000L, 3),// 22:45-23:45 深睡 60m
                s(Sample.SLEEP, t0 + 105 * 60_000L, t0 + 135 * 60_000L, 4) // 23:45-00:15 REM 30m
        );
        HealthInsight.SleepStats st = HealthInsight.sleepStats(samples);
        assertEquals(30 * 60_000L, st.lightMs);
        assertEquals(60 * 60_000L, st.deepMs);
        assertEquals(30 * 60_000L, st.remMs);
        assertEquals(15 * 60_000L, st.awakeMs);
        assertEquals(135 * 60_000L, st.totalMs);
        assertEquals(120 * 60_000L, st.asleepMs);
        assertEquals(5.0, st.latencyMin, 1e-6);
        assertEquals(1, st.awakenings);
        assertEquals(120.0 / 135.0, st.efficiency, 1e-6);
        assertEquals(t0, st.firstStart);
        assertEquals(t0 + 135 * 60_000L, st.lastEnd);

        HealthInsight.SleepStats empty = HealthInsight.sleepStats(Collections.emptyList());
        assertEquals(0, empty.totalMs);
        assertEquals(-1.0, empty.efficiency, 1e-6);
        assertEquals(0, empty.awakenings);
    }

    @Test public void insightTextsAreNonEmptyAndToneMatchesCondition() {
        HealthInsight.Insight missing = HealthInsight.insight(HealthMetrics.HRV, null, null, null, null);
        assertTrue(missing.title.contains("基线收集中"));
        assertEquals(HealthTokens.TONE_NEUTRAL, missing.tone);

        HealthInsight.Insight temp = HealthInsight.insight(HealthMetrics.TEMPERATURE, 36.6, null, 36.5, 36.7);
        assertTrue(temp.title.contains("体温基线收集中"));
        assertEquals(HealthTokens.TONE_NEUTRAL, temp.tone);

        HealthInsight.Insight spo2Low = HealthInsight.insight(HealthMetrics.SPO2, 92.0, 96.0, 88.0, 97.0);
        assertTrue(spo2Low.title.contains("过低"));
        assertEquals(HealthTokens.TONE_BAD, spo2Low.tone);

        HealthInsight.Insight pressureHigh = HealthInsight.insight(HealthMetrics.PRESSURE, 80.0, 70.0, 60.0, 90.0);
        assertTrue(pressureHigh.title.contains("偏高"));
        assertEquals(HealthTokens.TONE_WARN, pressureHigh.tone);
        assertFalse(pressureHigh.suggestion.isEmpty());

        HealthInsight.Insight sleepGood = HealthInsight.insight(HealthMetrics.SLEEP, 480.0, 460.0, 420.0, 510.0);
        assertTrue(sleepGood.title.contains("充足"));
        assertEquals(HealthTokens.TONE_GOOD, sleepGood.tone);
    }

    @Test public void periodLabels() {
        assertEquals("今日", HealthInsight.periodLabel(0));
        assertEquals("近 7 天", HealthInsight.periodLabel(1));
        assertEquals("近 30 天", HealthInsight.periodLabel(2));
    }
}