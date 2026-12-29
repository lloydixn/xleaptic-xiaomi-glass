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
 * EmotionEngine（AI 情绪估算）单测：确定性、5 态表情、极性阈值、缺失项不参与、无数据空态、48 槽分布与小时聚合。
 */
public class EmotionEngineTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 3);
    private static final long T0 = DAY.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    private static final long H = 3_600_000L, M = 60_000L;

    private static DayLog day(List<Sample> samples) { return new DayLog(DAY, samples); }

    private static DayLog history(Double hrv, Double hr) {
        long t = DAY.minusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        List<Sample> list = new ArrayList<>();
        if (hrv != null) list.add(new Sample(Sample.HRV, t + 3 * H, t + 3 * H, hrv));
        if (hr != null) list.add(new Sample(Sample.HEART_RATE, t + 12 * H, t + 12 * H, hr));
        return new DayLog(DAY.minusDays(1), list);
    }

    /** 白天有数据的普通一天：HRV 55/基线 50、静息心率 70/基线 60、睡眠 7.5h、压力 20、步数 5000。 */
    private static DayLog calmDay() {
        List<Sample> list = new ArrayList<>();
        list.add(new Sample(Sample.HRV, T0 + 3 * H, T0 + 3 * H, 55));
        list.add(new Sample(Sample.SLEEP, T0, T0 + 5 * H, 3, DAY));
        list.add(new Sample(Sample.SLEEP, T0 + 5 * H, T0 + 450 * M, 2, DAY)); // 总入睡 7.5h（450 分钟）
        list.add(new Sample(Sample.HEART_RATE, T0 + 12 * H, T0 + 12 * H, 70));
        list.add(new Sample(Sample.HEART_RATE, T0 + 12 * H + 5 * M, T0 + 12 * H + 5 * M, 72));
        for (int i = 0; i < 4; i++) {
            long t = T0 + 9 * H + i * 30 * M;
            list.add(new Sample(Sample.PRESSURE, t, t, 20));
        }
        list.add(new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 900_000L, 5000));
        return day(list);
    }

    @Test public void deterministicScoreAndCalmFace() {
        DayLog d = calmDay();
        List<DayLog> hist = Collections.singletonList(history(50.0, 60.0));
        EmotionEngine.EmotionDay a = EmotionEngine.analyze(d, hist);
        EmotionEngine.EmotionDay b = EmotionEngine.analyze(d, hist);
        assertTrue(a.hasData);
        // HRV 55/50 → adj +0.333；静息心率 70/60 → adj −1；睡眠 7.5h → +0.7；压力 20 → +0.5714；步数 5000 → +1
        // Σc = 0.9+0.6+0.9+0.8+0.35 = 3.55；Σc·adj = 1.1371 → 3.0 + 2·0.3203 = 3.64
        assertEquals(3.64f, a.score, 0.005f);
        assertEquals(EmotionEngine.CALM, a.face);
        assertEquals("平静", a.label);
        assertEquals("正向", a.polarity);
        assertEquals(a.score, b.score, 0f);
        assertEquals(a.face, b.face);
        assertTrue(a.hasStress);
        assertEquals(20.0, a.stressAvg, 1e-9);
        assertEquals(20.0, a.stressMin, 1e-9);
        assertEquals(20.0, a.stressMax, 1e-9);
        assertTrue(a.basis.startsWith("AI 估算："));
        assertTrue(a.basis.contains("3.6"));
        assertTrue(a.note.contains("AI 估算"));
        assertTrue(a.note.contains("仅作趋势参考"));
    }

    @Test public void slotsOnlyFilledWhereStressOrHeartRateSamplesExist() {
        EmotionEngine.EmotionDay e = EmotionEngine.analyze(calmDay(), Collections.singletonList(history(50.0, 60.0)));
        assertEquals(48, e.slots.length);
        // 压力样本在 09:00–10:30（槽 18,19,20,21）；心率在 12:00 后（槽 24）。其余槽 NaN（不造点）
        for (int i = 0; i < 48; i++) {
            boolean has = (i >= 18 && i <= 21) || i == 24;
            if (has) assertFalse("slot " + i + " should have a value", Float.isNaN(e.slots[i]));
            else assertTrue("slot " + i + " should be NaN", Float.isNaN(e.slots[i]));
        }
        // 槽内值 = 日基调 3.64 + (40−20)/35×0.9 = +0.514 → 4.15（压力槽）；心率槽 3.64 + (−(71−70)/40)×0.3 ≈ 3.63
        assertEquals(4.15f, e.slots[18], 0.01f);
        assertEquals(3.63f, e.slots[24], 0.02f);
        assertEquals("情绪较好时段 09:00–10:00", e.period);
    }

    @Test public void emptyDayIsEmptyStateNotFakeData() {
        EmotionEngine.EmotionDay e = EmotionEngine.analyze(new DayLog(DAY, Collections.emptyList()), null);
        assertFalse(e.hasData);
        assertTrue(Float.isNaN(e.score));
        assertEquals(EmotionEngine.NEUTRAL, e.face);
        assertEquals("—", e.label);
        assertEquals("—", e.polarity);
        assertEquals("", e.period);
        assertFalse(e.hasStress);
        for (float v : e.slots) assertTrue(Float.isNaN(v));
        assertEquals("今日暂无本地健康数据", e.basis);
        assertFalse(EmotionEngine.analyze(null, null).hasData);
    }

    @Test public void highStressLowInputsGiveIrritableNegative() {
        // HRV 30/50 → adj −1；静息心率 72/60 → adj −1；睡眠 5h → −1；压力 70 → −0.857；步数 500 → −0.8
        List<Sample> list = new ArrayList<>();
        list.add(new Sample(Sample.HRV, T0 + 3 * H, T0 + 3 * H, 30));
        list.add(new Sample(Sample.SLEEP, T0, T0 + 5 * H, 3, DAY));
        list.add(new Sample(Sample.HEART_RATE, T0 + 12 * H, T0 + 12 * H, 72));
        for (int i = 0; i < 4; i++) list.add(new Sample(Sample.PRESSURE, T0 + 14 * H + i * 10 * M, T0 + 14 * H + i * 10 * M, 70));
        list.add(new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 900_000L, 500));
        EmotionEngine.EmotionDay e = EmotionEngine.analyze(day(list), Collections.singletonList(history(50.0, 60.0)));
        assertTrue(e.hasData);
        assertEquals(1.10f, e.score, 0.005f);
        assertEquals(EmotionEngine.IRRITABLE, e.face);
        assertEquals("烦躁", e.label);
        assertEquals("负向", e.polarity);
        assertTrue(e.hasStress);
        assertEquals(70.0, e.stressAvg, 1e-9);
    }

    @Test public void lowMoodWithoutHighStressIsLowFace() {
        // 同样低 HRV/睡眠，但压力不高（40）→ 不是烦躁而是低落
        List<Sample> list = new ArrayList<>();
        list.add(new Sample(Sample.HRV, T0 + 3 * H, T0 + 3 * H, 30));
        list.add(new Sample(Sample.SLEEP, T0, T0 + 4 * H, 3, DAY));
        list.add(new Sample(Sample.HEART_RATE, T0 + 12 * H, T0 + 12 * H, 78));
        list.add(new Sample(Sample.PRESSURE, T0 + 14 * H, T0 + 14 * H, 40));
        list.add(new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 900_000L, 0));
        EmotionEngine.EmotionDay e = EmotionEngine.analyze(day(list), Collections.singletonList(history(50.0, 70.0)));
        assertTrue(e.hasData);
        assertEquals(1.45f, e.score, 0.02f);
        assertTrue("score=" + e.score, e.score < EmotionEngine.NEG_THRESHOLD);
        assertEquals(EmotionEngine.LOW, e.face);
        assertEquals("低落", e.label);
        assertEquals("负向", e.polarity);
    }

    @Test public void happyWhenEverythingLooksGood() {
        // HRV 60/50（+0.667）、静息心率 60/60（0）、睡眠 8h（+0.7）、压力 15（+0.714）、步数 6000（+1）
        List<Sample> list = new ArrayList<>();
        list.add(new Sample(Sample.HRV, T0 + 3 * H, T0 + 3 * H, 60));
        list.add(new Sample(Sample.SLEEP, T0, T0 + 8 * H, 3, DAY));
        list.add(new Sample(Sample.HEART_RATE, T0 + 12 * H, T0 + 12 * H, 60));
        list.add(new Sample(Sample.PRESSURE, T0 + 14 * H, T0 + 14 * H, 15));
        list.add(new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 900_000L, 6000));
        EmotionEngine.EmotionDay e = EmotionEngine.analyze(day(list), Collections.singletonList(history(50.0, 60.0)));
        assertTrue(e.hasData);
        assertTrue("score=" + e.score, e.score >= 3.8f);
        assertEquals(EmotionEngine.HAPPY, e.face);
        assertEquals("开心", e.label);
        assertEquals("正向", e.polarity);
        assertEquals(4.21f, e.score, 0.01f);
    }

    @Test public void missingItemsDoNotParticipateAndNoBaselineStillCountsAbsoluteFactors() {
        // 只有睡眠 4h（−1）与压力 90（−1）：无 HRV/心率/步数、无历史 → 仍可估算（绝对阈值项不依赖基线）
        List<Sample> list = new ArrayList<>();
        list.add(new Sample(Sample.SLEEP, T0, T0 + 4 * H, 3, DAY));
        list.add(new Sample(Sample.PRESSURE, T0 + 14 * H, T0 + 14 * H, 90));
        EmotionEngine.EmotionDay e = EmotionEngine.analyze(day(list), null);
        assertTrue(e.hasData);
        // Σc = 0.9+0.8 = 1.7；Σc·adj = −1.7 → 3.0 + 2(−1) = 1.0
        assertEquals(1.0f, e.score, 0.005f);
        assertTrue(e.score < EmotionEngine.NEG_THRESHOLD);
        assertEquals("负向", e.polarity);
        // 高压力（≥55）且情绪分 < 2.4 → 烦躁
        assertEquals(EmotionEngine.IRRITABLE, e.face);
        // 无基线时 HRV/静息心率不参与（basis 里不出现 HRV）
        assertFalse(e.basis.contains("HRV"));
    }

    @Test public void faceAndPolarityThresholds() {
        assertEquals(EmotionEngine.HAPPY, EmotionEngine.faceOf(3.8f, false));
        assertEquals(EmotionEngine.CALM, EmotionEngine.faceOf(3.79f, false));
        assertEquals(EmotionEngine.CALM, EmotionEngine.faceOf(3.2f, false));
        assertEquals(EmotionEngine.NEUTRAL, EmotionEngine.faceOf(3.19f, false));
        assertEquals(EmotionEngine.NEUTRAL, EmotionEngine.faceOf(2.4f, false));
        assertEquals(EmotionEngine.LOW, EmotionEngine.faceOf(2.39f, false));
        assertEquals(EmotionEngine.IRRITABLE, EmotionEngine.faceOf(2.39f, true));
        assertEquals(EmotionEngine.LOW, EmotionEngine.faceOf(0f, false));
        assertEquals("开心", EmotionEngine.labelOf(EmotionEngine.HAPPY));
        assertEquals("平静", EmotionEngine.labelOf(EmotionEngine.CALM));
        assertEquals("一般", EmotionEngine.labelOf(EmotionEngine.NEUTRAL));
        assertEquals("低落", EmotionEngine.labelOf(EmotionEngine.LOW));
        assertEquals("烦躁", EmotionEngine.labelOf(EmotionEngine.IRRITABLE));
        assertEquals(3.2f, EmotionEngine.POS_THRESHOLD, 0f);
        assertEquals(1.8f, EmotionEngine.NEG_THRESHOLD, 0f);
    }

    @Test public void polarityBoundariesMatchThresholds() {
        // 中性：只有步数 2500 → adj 0 → 3.0
        List<Sample> list = new ArrayList<>();
        list.add(new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 900_000L, 2500));
        EmotionEngine.EmotionDay e = EmotionEngine.analyze(day(list), null);
        assertEquals(3.0f, e.score, 0.005f);
        assertEquals("中立", e.polarity);
        assertEquals(EmotionEngine.NEUTRAL, e.face);
    }

    @Test public void hourlyTakesMeanOfTwoSlotsAndKeepsMissingHoursNaN() {
        float[] slots = new float[48];
        Arrays.fill(slots, Float.NaN);
        slots[4] = 4.0f;          // 02:00–02:30
        slots[5] = 2.0f;          // 02:30–03:00 → hour 2 = 3.0
        slots[7] = 1.5f;          // hour 3 只有后半槽 → 1.5
        float[] hourly = EmotionEngine.hourly(slots);
        assertEquals(24, hourly.length);
        assertEquals(3.0f, hourly[2], 1e-6f);
        assertEquals(1.5f, hourly[3], 1e-6f);
        for (int h = 0; h < 24; h++) {
            if (h == 2 || h == 3) continue;
            assertTrue("hour " + h + " should be NaN", Float.isNaN(hourly[h]));
        }
        assertEquals(24, EmotionEngine.hourly(null).length);
        assertTrue(Float.isNaN(EmotionEngine.hourly(null)[0]));
    }

    @Test public void slotTimeFormatting() {
        assertEquals("00:00", EmotionEngine.slotTime(0));
        assertEquals("00:30", EmotionEngine.slotTime(1));
        assertEquals("09:30", EmotionEngine.slotTime(19));
        assertEquals("23:30", EmotionEngine.slotTime(47));
        assertEquals("12:00", EmotionEngine.slotTime(24));
    }
}