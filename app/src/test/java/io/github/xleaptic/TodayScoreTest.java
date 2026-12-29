package io.github.xleaptic;

import io.github.xleaptic.protocol.Sample;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import org.junit.Test;
import static org.junit.Assert.*;

/**
 * TodayScore 口径单测：正常、缺项、偏高/偏低、z 端点 clamp、几何平均（非算术平均）、
 * Open Wearables 睡眠 sigmoid、血氧/体温封顶、校准中/全缺、基线 = 近两日均值。
 */
public class TodayScoreTest {
    private static TodayScore.Input full(double hrv, double hrvBase, double rhr, double rhrBase,
                                         double sleepMin, double steps, double stress, double stressBase) {
        TodayScore.Input in = new TodayScore.Input();
        in.hrv = hrv; in.hrvBase = hrvBase;
        in.rhr = rhr; in.rhrBase = rhrBase;
        in.sleepMin = sleepMin;
        in.steps = steps;
        in.stress = stress; in.stressBase = stressBase;
        in.spo2Min = 97.0; in.temp = 36.5; in.tempBase = 36.5;
        in.baseDays = 2;
        return in;
    }

    private static TodayScore.Factor factor(TodayScore.Result r, String id) {
        for (TodayScore.Factor f : r.factors) if (f.id.equals(id)) return f;
        throw new AssertionError("missing factor " + id);
    }

    // ---- 1) 正常：5 项齐全 ----

    @Test public void normalDayComputesAllFiveFactorsAndGeometricTotal() {
        // HRV 47 / 基线 42 → z=1.125（≥0.5 锚点封顶）→ 95；静息心率 57 / 60 → z=-1.5（clamp 到 −0.5）→ 95；
        // 睡眠 9h → 100；步数 5700（114%）→ 99；压力 30 / 32 → 92。
        // 几何平均 = exp(Σw·ln s) = 96.76 → 97。
        TodayScore.Result r = TodayScore.compute(full(47, 42, 57, 60, 540, 5700, 30, 32));
        assertTrue(r.hasScore);
        assertFalse(r.calibrating);
        assertEquals(5, r.available);
        assertEquals(1.0, r.coverage, 1e-9);
        assertEquals(95, factor(r, "hrv").score);
        assertEquals(95, factor(r, "rhr").score);
        assertEquals(100, factor(r, "sleep").score);
        assertEquals(99, factor(r, "activity").score);
        assertEquals(92, factor(r, "stress").score);
        assertTrue("高于基线", factor(r, "hrv").status.contains("高于基线"));
        assertEquals("低于基线", factor(r, "rhr").status);
        assertEquals("充足", factor(r, "sleep").status);
        assertEquals("已达标", factor(r, "activity").status);
        assertEquals(97, r.total);
        assertEquals("状态很好", r.grade);
        assertEquals("依据 5/5 · 权重覆盖 100%", r.evidenceText());
        assertNull(r.capNote);
        assertTrue(r.summary.contains("昨晚睡了 9h00m"));
        assertEquals("仅用于观察个人趋势，不作医疗诊断", r.note);
    }

    // ---- 2) 缺项：按可用权重重归一，不补中性值 ----

    @Test public void missingStressIsDroppedAndRemainingWeightsRenormalized() {
        TodayScore.Input in = full(47, 42, 57, 60, 540, 5700, 30, 32);
        in.stress = null;
        TodayScore.Result r = TodayScore.compute(in);
        assertTrue(r.hasScore);
        assertEquals(4, r.available);
        assertEquals(0.90, r.coverage, 1e-9);
        TodayScore.Factor stress = factor(r, "stress");
        assertFalse(stress.available);
        assertEquals(-1, stress.score);
        assertEquals("缺失", stress.status);
        // exp((.3 ln95 + .15 ln95 + .3 ln100 + .15 ln99) / .90) = 97.30 → 97
        assertEquals(97, r.total);
        assertEquals("依据 4/5 · 权重覆盖 90%", r.evidenceText());
    }

    @Test public void weightBelowGateIsCalibratingEvenWhenPhysioPresent() {
        // 只有 HRV(缺) + RHR(.15) + 睡眠(.30) + 活动(.15) = 0.60 < 0.65 → 校准中
        TodayScore.Input in = new TodayScore.Input();
        in.rhr = 60.0; in.rhrBase = 60.0;
        in.sleepMin = 420.0;
        in.steps = 5000.0;
        in.baseDays = 2;
        TodayScore.Result r = TodayScore.compute(in);
        assertFalse(r.hasScore);
        assertTrue(r.calibrating);
        assertEquals(-1, r.total);
        assertEquals("校准中", r.grade);
        assertEquals(0.60, r.coverage, 1e-9);
        assertTrue(r.summary.contains("低于 65%"));
    }

    @Test public void missingPhysioBlocksScoreEvenWhenWeightIsEnough() {
        // 睡眠(.30)+活动(.15)+压力(.10)=0.55 → 权重与生理项都不足；再补一个无生理项场景：
        // 用睡眠+活动+压力+（假设权重仍不足）验证 !physio 分支：直接给满权重但去掉 HRV/RHR。
        TodayScore.Input in = new TodayScore.Input();
        in.sleepMin = 480.0; in.steps = 6000.0; in.stress = 30.0; in.stressBase = 30.0;
        TodayScore.Result r = TodayScore.compute(in);
        assertFalse(r.hasScore);
        assertTrue(r.calibrating);
        assertEquals("校准中", r.grade);
        assertFalse(factor(r, "hrv").available);
        assertFalse(factor(r, "rhr").available);
        // 只有静息心率（生理项）时：0.15 权重不足 → 校准中
        TodayScore.Input onlyRhr = new TodayScore.Input();
        onlyRhr.rhr = 60.0; onlyRhr.rhrBase = 60.0;
        TodayScore.Result r2 = TodayScore.compute(onlyRhr);
        assertFalse(r2.hasScore);
        assertTrue(r2.calibrating);
        assertTrue(r2.summary.contains("校准中"));
        assertTrue(r2.summary.contains("低于 65%"));
    }

    @Test public void allMissingShowsNoDataInsteadOfCalibrating() {
        TodayScore.Result r = TodayScore.compute(new TodayScore.Input());
        assertFalse(r.hasScore);
        assertFalse(r.calibrating);
        assertEquals("暂无数据", r.grade);
        assertEquals(0, r.available);
        assertEquals(0.0, r.coverage, 1e-9);
        for (TodayScore.Factor f : r.factors) {
            assertFalse(f.available);
            assertEquals("缺失", f.status);
        }
    }

    @Test public void todayWithoutHistoryIsCalibrating() {
        // 今日有 HRV / 静息心率，但近 2 天没有任何历史 → 生理项基线缺失 → 校准中
        TodayScore.Input in = new TodayScore.Input();
        in.hrv = 50.0; in.hrvBase = null;
        in.rhr = 60.0; in.rhrBase = null;
        in.sleepMin = 480.0; in.steps = 6000.0;
        in.baseDays = 0;
        TodayScore.Result r = TodayScore.compute(in);
        assertFalse(r.hasScore);
        assertTrue(r.calibrating);
        assertEquals("校准中", r.grade);
        assertEquals("校准中", factor(r, "hrv").status);
        assertEquals("校准中", factor(r, "rhr").status);
        assertEquals("50 ms", factor(r, "hrv").raw); // 原始值保留，只缺基线
    }

    @Test public void singleHistoryDayStillProducesScore() {
        // 不足 2 天用已有天数：baseDays=1
        TodayScore.Input in = full(47, 42, 57, 60, 540, 5700, 30, 32);
        in.baseDays = 1;
        TodayScore.Result r = TodayScore.compute(in);
        assertTrue(r.hasScore);
        assertEquals(97, r.total);
    }

    // ---- 3) 偏高 / 偏低 ----

    @Test public void veryLowHrvAndLowSleepAndLowStepsDragScoreDown() {
        // HRV 20 / 60 → 极低 → 10；静息心率 80 / 60 → 偏高 → 10；睡眠 5h → 52；活动 20% → 42；
        // 压力 64 / 32 = 2.0 → 20。
        TodayScore.Input in = full(20, 60, 80, 60, 300, 1000, 64, 32);
        TodayScore.Result r = TodayScore.compute(in);
        assertEquals(10, factor(r, "hrv").score);
        assertEquals(10, factor(r, "rhr").score);
        assertEquals(52, factor(r, "sleep").score);
        assertEquals(42, factor(r, "activity").score);
        assertEquals(19, factor(r, "stress").score); // 比值 2.0：1.8→28、2.2→10 之间线性 → 19
        assertEquals("低于基线", factor(r, "hrv").status);
        assertEquals("偏高", factor(r, "rhr").status);
        assertEquals("不足", factor(r, "sleep").status);
        assertEquals("偏少", factor(r, "activity").status);
        assertEquals("高于基线", factor(r, "stress").status);
        assertTrue("低分日总分应很低，实际 " + r.total, r.total <= 30);
        assertEquals("需要充分休息", r.grade);
    }

    @Test public void goodDayWithLowStressScoresHigh() {
        TodayScore.Input in = full(60, 42, 56, 60, 510, 6500, 20, 40);
        TodayScore.Result r = TodayScore.compute(in);
        assertEquals(95, factor(r, "hrv").score);   // z = ln(60/42)/.1 = 3.56 → clamp 0.5 → 95
        assertEquals(95, factor(r, "rhr").score);   // z = -2 → clamp -0.5 → 95
        assertTrue(r.total >= 90);
        assertEquals("状态很好", r.grade);
    }

    // ---- 4) z 端点 clamp ----

    @Test public void zScoresAreClampedAtEndpoints() {
        // HRV 极高：ln(100/30)/0.1 = 12 → clamp +2.5：HRV 映射表最后一个锚点是 0.5 → 95（不是 100）
        TodayScore.Result high = TodayScore.compute(full(100, 30, 60, 60, 480, 5000, 30, 30));
        assertEquals(95, factor(high, "hrv").score);
        assertTrue(factor(high, "hrv").note.contains("z 2.50"));
        // HRV 极低：ln(10/60)/0.1 = -17.9 → clamp −2.5 → 10
        TodayScore.Result low = TodayScore.compute(full(10, 60, 60, 60, 480, 5000, 30, 30));
        assertEquals(10, factor(low, "hrv").score);
        assertTrue(factor(low, "hrv").note.contains("z -2.50"));
        // 静息心率极高：z = (90-60)/2 = 15 → clamp 2.5 → 10
        TodayScore.Result rhrHigh = TodayScore.compute(full(50, 50, 90, 60, 480, 5000, 30, 30));
        assertEquals(10, factor(rhrHigh, "rhr").score);
        assertTrue(factor(rhrHigh, "rhr").note.contains("z 2.50"));
        // 静息心率极低：z = (45-60)/2 = -7.5 → clamp −2.5 → 低于第一个锚点 −0.5 → 95
        TodayScore.Result rhrLow = TodayScore.compute(full(50, 50, 45, 60, 480, 5000, 30, 30));
        assertEquals(95, factor(rhrLow, "rhr").score);
        assertTrue(factor(rhrLow, "rhr").note.contains("z -2.50"));
        // 直接验证映射函数端点 clamp
        assertEquals(10.0, TodayScore.rawScore("hrv", -99), 1e-9);
        assertEquals(95.0, TodayScore.rawScore("hrv", 99), 1e-9);
        assertEquals(95.0, TodayScore.rawScore("rhr", -99), 1e-9);
        assertEquals(10.0, TodayScore.rawScore("rhr", 99), 1e-9);
        assertEquals(30.0, TodayScore.rawScore("activity", -1), 1e-9);
        assertEquals(100.0, TodayScore.rawScore("activity", 5), 1e-9);
        assertEquals(100.0, TodayScore.rawScore("stress", 0.1), 1e-9);
        assertEquals(10.0, TodayScore.rawScore("stress", 9), 1e-9);
    }

    // ---- 5) 几何平均（不是算术平均） ----

    @Test public void geometricMeanPunishesLowFactorsUnlikeArithmeticMean() {
        // 两个因子：100 与 25 → 几何平均 50，而算术平均 62.5
        assertEquals(50.0, TodayScore.geometricMean(new double[]{100, 25}, new double[]{0.5, 0.5}), 1e-9);
        assertEquals(90.0, TodayScore.geometricMean(new double[]{90, 90, 90}, new double[]{0.2, 0.3, 0.5}), 1e-9);
        double geo = TodayScore.geometricMean(new double[]{100, 10}, new double[]{0.3, 0.3});
        assertEquals(Math.sqrt(1000.0), geo, 1e-9);
        assertTrue(geo < (100 + 10) / 2.0);
        assertEquals(0.0, TodayScore.geometricMean(new double[]{100}, new double[]{0}), 1e-12);
    }

    @Test public void totalIsGeometricNotArithmeticWhenOneFactorIsLow() {
        // HRV 20/60 → 10；静息心率 50/60 → 95；睡眠 7h → 100；步数 2000 → 55；压力 32/32 → 90。
        TodayScore.Result r = TodayScore.compute(full(20, 60, 50, 60, 420, 2000, 32, 32));
        double[] s = {10, 95, 100, 55, 90};
        double[] w = {0.30, 0.15, 0.30, 0.15, 0.10};
        assertEquals(10, factor(r, "hrv").score);
        assertEquals(95, factor(r, "rhr").score);
        assertEquals(100, factor(r, "sleep").score);
        assertEquals(55, factor(r, "activity").score);
        assertEquals(90, factor(r, "stress").score);
        double arithmetic = 0;
        for (int i = 0; i < s.length; i++) arithmetic += s[i] * w[i];
        double geo = TodayScore.geometricMean(s, w); // 44.99
        assertEquals(64.5, arithmetic, 1e-9);
        assertEquals(44.9922, geo, 1e-3);
        assertEquals(45, r.total);
        assertTrue("几何平均总分必须明显低于加权算术平均", r.total < arithmetic - 15);
        assertEquals("需要歇一歇", r.grade);
    }

    // ---- 6) Open Wearables 睡眠时长 sigmoid ----

    @Test public void sleepDurationFollowsOpenWearablesSigmoid() {
        assertEquals(100, TodayScore.sleepDurationScore(7.0));
        assertEquals(100, TodayScore.sleepDurationScore(8.0));
        assertEquals(100, TodayScore.sleepDurationScore(9.0));
        assertEquals(85, TodayScore.sleepDurationScore(6.0));  // 100*(1+e^-3)/(1+e^-1.5) = 85.83
        assertEquals(52, TodayScore.sleepDurationScore(5.0));  // 52.49
        assertEquals(19, TodayScore.sleepDurationScore(4.0));  // 19.15
        assertEquals(82, TodayScore.sleepDurationScore(10.0)); // 过睡 k=0.8, mid=11, anchor=9 → 82.93
        assertEquals(60, TodayScore.sleepDurationScore(11.0)); // 60.09
        assertEquals(50, TodayScore.sleepDurationScore(14.0)); // 过睡下限 50
        // 与 Open Wearables scoring_primitives.score_sigmoid 公式一致
        assertEquals(52.4894, TodayScore.scoreSigmoid(5.0, -1.5, 100, 5.0, 7.0), 1e-3);
        assertEquals(85.8279, TodayScore.scoreSigmoid(6.0, -1.5, 100, 5.0, 7.0), 1e-3);
        // 睡眠分接入总分：7h 与 9h 都拿 100，6h 拿 85
        TodayScore.Result six = TodayScore.compute(full(47, 42, 57, 60, 360, 5700, 30, 32));
        assertEquals(85, factor(six, "sleep").score);
        assertEquals("不足", factor(six, "sleep").status);
        TodayScore.Result longSleep = TodayScore.compute(full(47, 42, 57, 60, 600, 5700, 30, 32));
        assertEquals(82, factor(longSleep, "sleep").score);
        assertEquals("偏长", factor(longSleep, "sleep").status);
    }

    // ---- 7) 血氧 / 体温封顶（Summit Recovery 思路） ----

    @Test public void lowSpo2AndHighTemperatureCapTotal() {
        // 原始几何平均 97 → 血氧最低 88% 封顶 55
        TodayScore.Input in = full(47, 42, 57, 60, 540, 5700, 30, 32);
        in.spo2Min = 88.0;
        TodayScore.Result r = TodayScore.compute(in);
        assertEquals(55, r.total);
        assertNotNull(r.capNote);
        assertTrue(r.capNote.contains("封顶 55"));
        assertEquals("一般", r.grade);

        // 血氧 92% → 封顶 75
        TodayScore.Input in2 = full(47, 42, 57, 60, 540, 5700, 30, 32);
        in2.spo2Min = 92.0;
        TodayScore.Result r2 = TodayScore.compute(in2);
        assertEquals(75, r2.total);
        assertTrue(r2.capNote.contains("封顶 75"));
        assertEquals("状态不错", r2.grade);

        // 血氧 94% 不触发封顶（边界）
        TodayScore.Input in3 = full(47, 42, 57, 60, 540, 5700, 30, 32);
        in3.spo2Min = 94.0;
        assertEquals(97, TodayScore.compute(in3).total);

        // 体温偏离基线 0.5°C → 封顶 75；0.4°C 不封顶
        TodayScore.Input in4 = full(47, 42, 57, 60, 540, 5700, 30, 32);
        in4.temp = 37.0; in4.tempBase = 36.5;
        TodayScore.Result r4 = TodayScore.compute(in4);
        assertEquals(75, r4.total);
        assertTrue(r4.capNote.contains("体温偏离基线"));
        TodayScore.Input in5 = full(47, 42, 57, 60, 540, 5700, 30, 32);
        in5.temp = 36.9; in5.tempBase = 36.5;
        assertEquals(97, TodayScore.compute(in5).total);

        // 血氧 88% + 体温偏高 → 取更严的封顶 55
        in4.spo2Min = 88.0;
        TodayScore.Result both = TodayScore.compute(in4);
        assertEquals(55, both.total);
        assertTrue(both.capNote.contains("55") && both.capNote.contains("75"));
    }

    // ---- 8) 等级词 ----

    @Test public void gradeWordsAtBoundaries() {
        assertEquals("状态很好", TodayScore.gradeOf(100));
        assertEquals("状态很好", TodayScore.gradeOf(85));
        assertEquals("状态不错", TodayScore.gradeOf(84));
        assertEquals("状态不错", TodayScore.gradeOf(70));
        assertEquals("一般", TodayScore.gradeOf(69));
        assertEquals("一般", TodayScore.gradeOf(55));
        assertEquals("需要歇一歇", TodayScore.gradeOf(54));
        assertEquals("需要歇一歇", TodayScore.gradeOf(40));
        assertEquals("需要充分休息", TodayScore.gradeOf(39));
    }

    @Test public void minutesFormatting() {
        assertEquals("9h00m", TodayScore.hm(540));
        assertEquals("7h36m", TodayScore.hm(456));
        assertEquals("42m", TodayScore.hm(42));
    }

    // ---- 9) 基线 = 最近 2 天（不含今天）日级均值 ----

    private static final LocalDate DAY = LocalDate.of(2026, 12, 3);
    private static final long T0 = DAY.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    private static final long H = 3_600_000L;

    private static DayLog day(LocalDate d, Double hrv1, Double hrv2, Double hr, Double pressure, Double temp,
                              Double sleepHours, Double steps) {
        List<Sample> list = new java.util.ArrayList<>();
        long t0 = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        if (hrv1 != null) list.add(new Sample(Sample.HRV, t0 + 3 * H, t0 + 3 * H, hrv1));
        if (hrv2 != null) list.add(new Sample(Sample.HRV, t0 + 4 * H, t0 + 4 * H, hrv2));
        if (hr != null) list.add(new Sample(Sample.HEART_RATE, t0 + 12 * H, t0 + 12 * H, hr));
        if (pressure != null) list.add(new Sample(Sample.PRESSURE, t0 + 10 * H, t0 + 10 * H, pressure));
        if (temp != null) list.add(new Sample(Sample.TEMPERATURE, t0 + 2 * H, t0 + 2 * H, temp));
        if (sleepHours != null) list.add(new Sample(Sample.SLEEP, t0, t0 + (long) (sleepHours * H), 3, d));
        if (steps != null) list.add(new Sample(Sample.STEPS, t0 + 9 * H, t0 + 9 * H + 900_000L, steps));
        return new DayLog(d, list);
    }

    @Test public void baselineIsMeanOfPreviousTwoCalendarDaysExcludingToday() {
        DayLog today = day(DAY, 47.0, null, 70.0, 30.0, 36.5, 9.0, 5700.0);
        DayLog y1 = day(DAY.minusDays(1), 38.0, 42.0, 62.0, 40.0, 36.4, 8.0, 6000.0);
        DayLog y2 = day(DAY.minusDays(2), 44.0, null, 58.0, 38.0, 36.6, 7.0, 4000.0);
        DayLog empty = new DayLog(DAY.minusDays(3), Collections.emptyList());
        TodayScore.Input in = TodayScore.inputFor(today, Arrays.asList(y1, y2, empty));

        assertEquals(47.0, in.hrv, 1e-9);
        assertEquals((40.0 + 44.0) / 2, in.hrvBase, 1e-9);     // (y1 均值 40 + y2 44) / 2 = 42
        assertEquals(60.0, in.rhrBase, 1e-9);                  // (62 + 58) / 2
        assertEquals(39.0, in.stressBase, 1e-9);               // (40 + 38) / 2
        assertEquals(36.5, in.tempBase, 1e-9);                 // (36.4 + 36.6) / 2
        assertEquals(450.0, in.sleepBase, 1e-9);               // (480 + 420) / 2 分钟
        assertEquals(2, in.baseDays);
        assertTrue(TodayScore.compute(in).hasScore);
    }

    @Test public void baselineUsesAvailableDaysWhenHistoryHasOneDay() {
        DayLog today = day(DAY, 47.0, null, 57.0, 30.0, 36.5, 9.0, 5700.0);
        DayLog y1 = day(DAY.minusDays(1), 42.0, null, 60.0, 32.0, 36.5, 8.0, 6000.0);
        TodayScore.Input in = TodayScore.inputFor(today, Collections.singletonList(y1));
        assertEquals(42.0, in.hrvBase, 1e-9);
        assertEquals(60.0, in.rhrBase, 1e-9);
        assertEquals(1, in.baseDays);
        TodayScore.Result r = TodayScore.compute(in);
        assertTrue(r.hasScore);
        assertEquals(97, r.total); // 与两日基线数值相同时同分（47/42, 57/60, 9h, 5700, 30/32）
    }

    @Test public void baselineIsNullWithoutHistory() {
        DayLog today = day(DAY, 47.0, null, 70.0, 30.0, 36.5, 9.0, 5700.0);
        TodayScore.Input in = TodayScore.inputFor(today, Collections.emptyList());
        assertNull(in.hrvBase);
        assertNull(in.rhrBase);
        assertNull(in.stressBase);
        assertNull(in.tempBase);
        assertEquals(0, in.baseDays);
        TodayScore.Result r = TodayScore.compute(in);
        assertFalse(r.hasScore);
        assertTrue(r.calibrating);
        assertEquals("校准中", r.grade);
    }

    @Test public void restingHeartRatePrefersSleepingHeartRate() {
        // 睡眠窗口 0–6h 内有 HR 58/62（均值 60），日间有 HR 90 → 静息心率取睡眠心率 60
        DayLog d = new DayLog(DAY, Arrays.asList(
                new Sample(Sample.SLEEP, T0, T0 + 6 * H, 3, DAY),
                new Sample(Sample.HEART_RATE, T0 + 1 * H, T0 + 1 * H, 58),
                new Sample(Sample.HEART_RATE, T0 + 2 * H, T0 + 2 * H, 62),
                new Sample(Sample.HEART_RATE, T0 + 13 * H, T0 + 13 * H, 90)));
        assertEquals(60.0, TodayScore.restingHeartRate(d), 1e-9);
        // 没有睡眠记录时取最低 10% 均值（10 个样本中最小的 1 个）
        List<Sample> hr = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) hr.add(new Sample(Sample.HEART_RATE, T0 + i * H, T0 + i * H, 60 + i));
        DayLog noSleep = new DayLog(DAY, hr);
        assertEquals(60.0, TodayScore.restingHeartRate(noSleep), 1e-9);
        assertNull(TodayScore.restingHeartRate(null));
    }

    @Test public void dailyAggregatesHandleMissingMetrics() {
        DayLog d = new DayLog(DAY, Collections.emptyList());
        assertNull(TodayScore.sleepMinutes(d));
        assertNull(TodayScore.spo2Min(d));
        assertNull(TodayScore.stepsOf(d));
        TodayScore.Input in = TodayScore.inputFor(d, null);
        assertNull(in.hrv); assertNull(in.rhr); assertNull(in.steps);
        assertEquals(0, in.baseDays);
    }
}