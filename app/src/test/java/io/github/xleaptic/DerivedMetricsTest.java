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
 * DerivedMetrics 单测：步长/里程/热量估算、三环进度与活动得分、运动检测（步行/跑步/运动，骑行不推断）、空态。
 */
public class DerivedMetricsTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 3);
    private static final long T0 = DAY.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    private static final long M = 60_000L, H = 3_600_000L;

    // ---- 步长 / 里程 / 热量 ----

    @Test public void strideDistanceAndCaloriesEstimates() {
        assertEquals(0.7055, DerivedMetrics.strideMeters(170), 1e-9);        // 0.415 × 1.70
        assertEquals(0.415, DerivedMetrics.strideMeters(100), 1e-9);         // 下限 100 cm（0.415 × 1.00）
        assertEquals(0.9545, DerivedMetrics.strideMeters(230), 1e-9);        // 上限 230 cm
        assertEquals(0.415, DerivedMetrics.strideMeters(20), 1e-9);          // 低于范围 → clamp 到 100 cm
        assertEquals(0.9545, DerivedMetrics.strideMeters(400), 1e-9);        // 高于范围 → clamp 到 230 cm
        assertEquals(3.5275, DerivedMetrics.distanceKm(5000, 170), 1e-9);
        assertEquals(0.0, DerivedMetrics.distanceKm(-50, 170), 1e-9);
        assertEquals(162.5, DerivedMetrics.caloriesKcal(5000, 65), 1e-9);    // 5000 × 65 × 0.0005
        assertEquals(0.0, DerivedMetrics.caloriesKcal(-1, 65), 1e-9);
        assertEquals(0.0, DerivedMetrics.distanceKm(0, 200), 1e-12);
    }

    @Test public void ringProgressAndActivityScore() {
        assertEquals(-1.0, DerivedMetrics.stepsProgress(null), 1e-9);
        assertEquals(-1.0, DerivedMetrics.stepsProgress(-5L), 1e-9);
        assertEquals(0.5, DerivedMetrics.stepsProgress(2500L), 1e-9);
        assertEquals(1.0, DerivedMetrics.stepsProgress(6000L), 1e-9);        // 封顶 1.0（环不溢出）
        assertEquals(-1.0, DerivedMetrics.distanceProgress(null), 1e-9);
        assertEquals(1.0, DerivedMetrics.distanceProgress(6.0), 1e-9);
        assertEquals(0.5, DerivedMetrics.caloriesProgress(150.0), 1e-9);
        assertEquals(-1.0, DerivedMetrics.caloriesProgress(null), 1e-9);

        assertEquals(-1, DerivedMetrics.activityScore(null, 1.0, 50.0));
        // 三环全满 → 100
        assertEquals(100, DerivedMetrics.activityScore(5000L, 3.0, 300.0));
        // 步数满(50) + 里程满(25) + 热量 162.5/300=54.17% → 13.54 → 88.54 → 89
        assertEquals(89, DerivedMetrics.activityScore(5000L, 3.0, 162.5));
        // 只有步数 2500 → 50% × 0.5 = 25
        assertEquals(25, DerivedMetrics.activityScore(2500L, null, null));
        // 超过目标也按 1.0 计
        assertEquals(100, DerivedMetrics.activityScore(9000L, 8.0, 500.0));
        // 0 步 → 0
        assertEquals(0, DerivedMetrics.activityScore(0L, 0.0, 0.0));
    }

    @Test public void hourlyDistanceAndCaloriesBuckets() {
        DayLog day = new DayLog(DAY, Arrays.asList(
                new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 15 * M, 1000),
                new Sample(Sample.STEPS, T0 + 18 * H, T0 + 18 * H + 15 * M, 2000)));
        float[] km = DerivedMetrics.hourlyDistance(day, 170);
        float[] kcal = DerivedMetrics.hourlyCalories(day, 65);
        assertEquals(24, km.length);
        assertEquals(1000 * 0.7055 / 1000.0, km[9], 1e-4);
        assertEquals(2000 * 0.7055 / 1000.0, km[18], 1e-4);
        assertEquals(0f, km[0], 0f);
        assertEquals(1000 * 65 * 0.0005, kcal[9], 1e-3);
        assertEquals(2000 * 65 * 0.0005, kcal[18], 1e-3);
        assertEquals(0f, kcal[12], 0f);
        // 空/null 天不造数
        for (float v : DerivedMetrics.hourlyDistance(null, 170)) assertEquals(0f, v, 0f);
        for (float v : DerivedMetrics.hourlyCalories(new DayLog(DAY, Collections.emptyList()), 65)) assertEquals(0f, v, 0f);
    }

    // ---- 运动检测 ----

    @Test public void sportsDetectsRunWalkAndExerciseButNeverCycling() {
        List<Sample> list = new ArrayList<>();
        // 跑步：09:00 两个 15 分钟桶 900 + 850 步（60 / 56.7 步/分）→ 合并为 1 条跑步 1750 步
        list.add(new Sample(Sample.STEPS, T0 + 9 * H, T0 + 9 * H + 15 * M, 900));
        list.add(new Sample(Sample.STEPS, T0 + 9 * H + 15 * M, T0 + 9 * H + 30 * M, 850));
        // 步行：10:00 一个桶 300 步（20 步/分）
        list.add(new Sample(Sample.STEPS, T0 + 10 * H, T0 + 10 * H + 15 * M, 300));
        // 低活动桶（2 步/分，30 步）→ 不构成运动
        list.add(new Sample(Sample.STEPS, T0 + 12 * H, T0 + 12 * H + 15 * M, 30));
        // 心率高群在跑步窗口内（09:05–09:20，130 bpm）→ 与跑步重叠，不应重复记为「运动」
        for (int i = 0; i < 4; i++) {
            list.add(new Sample(Sample.HEART_RATE, T0 + 9 * H + 5 * M + i * 5 * M, T0 + 9 * H + 5 * M + i * 5 * M, 130));
        }
        // 独立心率高群：15:00–15:12，每 3 分钟 120 bpm（5 个样本，12 分钟）→ 「运动」
        for (int i = 0; i < 5; i++) {
            list.add(new Sample(Sample.HEART_RATE, T0 + 15 * H + i * 3 * M, T0 + 15 * H + i * 3 * M, 120));
        }
        List<DerivedMetrics.SportSession> sports = DerivedMetrics.sports(new DayLog(DAY, list));
        assertEquals(3, sports.size());
        assertEquals("跑步", sports.get(0).type);
        assertEquals(1750, sports.get(0).steps);
        assertEquals(T0 + 9 * H, sports.get(0).startMillis);
        assertEquals(T0 + 9 * H + 30 * M, sports.get(0).endMillis);
        assertEquals("09:00–09:30 · 1750 步 · 30 分钟", sports.get(0).detail);
        assertEquals("步行", sports.get(1).type);
        assertEquals(300, sports.get(1).steps);
        assertEquals("10:00–10:15 · 300 步 · 15 分钟", sports.get(1).detail);
        assertEquals("运动", sports.get(2).type);
        assertEquals(0, sports.get(2).steps);
        assertEquals("15:00–15:12 · 平均心率 120 bpm · 12 分钟", sports.get(2).detail);
        for (DerivedMetrics.SportSession s : sports) assertNotEquals("骑行", s.type);
    }

    @Test public void shortOrSparseHighHeartRateIsNotAnExerciseSession() {
        List<Sample> list = new ArrayList<>();
        // 只有 3 个样本、跨度 9 分钟 → 不满足「≥4 样本且 ≥12 分钟」
        for (int i = 0; i < 3; i++) list.add(new Sample(Sample.HEART_RATE, T0 + 15 * H + i * 4 * M, T0 + 15 * H + i * 4 * M, 125));
        // 只有 1 个尖峰 150 bpm
        list.add(new Sample(Sample.HEART_RATE, T0 + 19 * H, T0 + 19 * H, 150));
        assertTrue(DerivedMetrics.sports(new DayLog(DAY, list)).isEmpty());
    }

    @Test public void sportsMergeOnlySameTypeWithin20Minutes() {
        List<Sample> list = new ArrayList<>();
        // 步行桶 08:00 与 08:30（间隔 15 分钟 ≤ 20）→ 合并
        list.add(new Sample(Sample.STEPS, T0 + 8 * H, T0 + 8 * H + 15 * M, 300));
        list.add(new Sample(Sample.STEPS, T0 + 8 * H + 30 * M, T0 + 8 * H + 45 * M, 300));
        // 步行桶 11:00（距 08:45 超过 20 分钟）→ 新一段
        list.add(new Sample(Sample.STEPS, T0 + 11 * H, T0 + 11 * H + 15 * M, 300));
        // 跑步 13:00 → 类型不同，单独一段
        list.add(new Sample(Sample.STEPS, T0 + 13 * H, T0 + 13 * H + 15 * M, 900));
        List<DerivedMetrics.SportSession> sports = DerivedMetrics.sports(new DayLog(DAY, list));
        assertEquals(3, sports.size());
        assertEquals("步行", sports.get(0).type);
        assertEquals(600, sports.get(0).steps);
        assertEquals("步行", sports.get(1).type);
        assertEquals(300, sports.get(1).steps);
        assertEquals("跑步", sports.get(2).type);
        assertEquals(900, sports.get(2).steps);
    }

    @Test public void emptyOrNullDayHasNoSports() {
        assertTrue(DerivedMetrics.sports(null).isEmpty());
        assertTrue(DerivedMetrics.sports(new DayLog(DAY, Collections.emptyList())).isEmpty());
    }
}