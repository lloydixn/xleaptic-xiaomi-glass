package io.github.xleaptic;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 由已接入的戒指数据派生的本地估算（v0.6），全部标注「估算」，不伪造原始测量：
 * <ul>
 *   <li>里程：步数 × 步长，步长 = 0.415 × 身高（常用步行步长经验公式）；</li>
 *   <li>热量：步数 × 体重(kg) × 0.0005 kcal（步行能耗常用估算）；</li>
 *   <li>活动得分：三环完成度（步数 50% / 里程 25% / 热量 25%，目标 5000 步 / 3 km / 300 kcal），0–100；</li>
 *   <li>运动：步数 15 分钟分桶的步频（≥50 步/分 → 跑步，≥13 步/分 → 步行，合并间隔 ≤20 分钟的相邻桶），
 *       以及心率 ≥110 bpm 持续 ≥12 分钟且与步数活动不重叠时的「运动」记录。
 *       戒指没有踏频/速度传感器，不推断「骑行」，文档中说明。</li>
 * </ul>
 */
final class DerivedMetrics {
    static final int STEPS_TARGET = 5000;
    static final double DISTANCE_TARGET_KM = 3.0;
    static final double CALORIES_TARGET = 300;

    private DerivedMetrics() {}

    static final class SportSession {
        final long startMillis, endMillis;
        final String type;      // 步行 / 跑步 / 运动
        final long steps;
        final String detail;

        SportSession(long startMillis, long endMillis, String type, long steps, String detail) {
            this.startMillis = startMillis;
            this.endMillis = endMillis;
            this.type = type;
            this.steps = steps;
            this.detail = detail;
        }
    }

    /** 步长（米）= 0.415 × 身高(cm) / 100。 */
    static double strideMeters(double heightCm) {
        return 0.415 * Math.max(100, Math.min(230, heightCm)) / 100.0;
    }

    static double distanceKm(long steps, double heightCm) {
        return Math.max(0, steps) * strideMeters(heightCm) / 1000.0;
    }

    static double caloriesKcal(long steps, double weightKg) {
        return Math.max(0, steps) * weightKg * 0.0005;
    }

    static double stepsProgress(Long steps) {
        return steps == null || steps < 0 ? -1 : Math.min(1.0, steps / (double) STEPS_TARGET);
    }

    static double distanceProgress(Double km) {
        return km == null ? -1 : Math.min(1.0, km / DISTANCE_TARGET_KM);
    }

    static double caloriesProgress(Double kcal) {
        return kcal == null ? -1 : Math.min(1.0, kcal / CALORIES_TARGET);
    }

    /** 活动得分 0–100；无步数返回 -1。 */
    static int activityScore(Long steps, Double distanceKm, Double caloriesKcal) {
        if (steps == null) return -1;
        double s = Math.min(1.0, steps / (double) STEPS_TARGET);
        double d = Math.min(1.0, (distanceKm == null ? 0 : distanceKm) / DISTANCE_TARGET_KM);
        double c = Math.min(1.0, (caloriesKcal == null ? 0 : caloriesKcal) / CALORIES_TARGET);
        return Math.round(100f * (0.5f * (float) s + 0.25f * (float) d + 0.25f * (float) c));
    }

    static float[] hourlyDistance(DayLog day, double heightCm) {
        float[] km = new float[24];
        List<Sample> steps = day == null ? new ArrayList<>() : day.get(Sample.STEPS);
        double perStep = strideMeters(heightCm) / 1000.0;
        for (Sample s : steps) {
            int h = Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()).getHour();
            km[h] += (float) (Math.max(0, s.value) * perStep);
        }
        return km;
    }

    static float[] hourlyCalories(DayLog day, double weightKg) {
        float[] kcal = new float[24];
        List<Sample> steps = day == null ? new ArrayList<>() : day.get(Sample.STEPS);
        for (Sample s : steps) {
            int h = Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()).getHour();
            kcal[h] += (float) (Math.max(0, s.value) * weightKg * 0.0005);
        }
        return kcal;
    }

    /** 运动记录（步行 / 跑步 / 运动），按开始时间排序。无数据返回空列表。 */
    static List<SportSession> sports(DayLog day) {
        List<SportSession> out = new ArrayList<>();
        if (day == null) return out;
        ZoneId zone = ZoneId.systemDefault();
        // ---- 1) 步数分桶 → 步行 / 跑步 ----
        List<Sample> steps = day.get(Sample.STEPS);
        long pendStart = -1, pendEnd = -1, pendSteps = 0;
        String pendType = null;
        for (Sample s : steps) {
            long start = s.startMillis;
            long end = s.endMillis > start ? s.endMillis : start + 15 * 60_000L;
            double minutes = Math.max(1.0, (end - start) / 60_000.0);
            double cadence = s.value / minutes;
            String type = cadence >= 50 && s.value >= 200 ? "跑步" : (cadence >= 13 && s.value >= 60 ? "步行" : null);
            if (type == null) {
                flushSport(out, pendStart, pendEnd, pendType, pendSteps, zone);
                pendStart = -1; pendSteps = 0; pendType = null;
                continue;
            }
            if (type.equals(pendType) && pendStart >= 0 && start - pendEnd <= 20 * 60_000L) {
                pendEnd = Math.max(pendEnd, end);
                pendSteps += Math.round(s.value);
            } else {
                flushSport(out, pendStart, pendEnd, pendType, pendSteps, zone);
                pendStart = start; pendEnd = end; pendSteps = Math.round(s.value); pendType = type;
            }
        }
        flushSport(out, pendStart, pendEnd, pendType, pendSteps, zone);

        // ---- 2) 心率持续偏高（≥110 bpm，≥12 分钟，≥4 个样本）且不与步行/跑步重叠 → 运动 ----
        List<Sample> hr = day.get(Sample.HEART_RATE);
        long exStart = -1, exEnd = -1; int exCount = 0; double exSum = 0;
        for (Sample s : hr) {
            boolean high = s.value >= 110;
            if (high) {
                if (exStart >= 0 && s.startMillis - exEnd <= 10 * 60_000L) { exEnd = s.startMillis; exCount++; exSum += s.value; }
                else { flushExercise(out, exStart, exEnd, exCount, exSum, day, zone); exStart = s.startMillis; exEnd = s.startMillis; exCount = 1; exSum = s.value; }
            } else if (exStart >= 0 && s.startMillis - exEnd > 10 * 60_000L) {
                flushExercise(out, exStart, exEnd, exCount, exSum, day, zone);
                exStart = -1; exCount = 0; exSum = 0;
            }
        }
        flushExercise(out, exStart, exEnd, exCount, exSum, day, zone);
        out.sort((a, b) -> Long.compare(a.startMillis, b.startMillis));
        return out;
    }

    private static void flushSport(List<SportSession> out, long start, long end, String type, long steps, ZoneId zone) {
        if (start < 0 || steps <= 0) return;
        long span = Math.max(60_000L, end - start);
        String detail = HM.format(Instant.ofEpochMilli(start).atZone(zone)) + "–" + HM.format(Instant.ofEpochMilli(end).atZone(zone))
                + " · " + steps + " 步 · " + Math.round(span / 60_000.0) + " 分钟";
        out.add(new SportSession(start, end, type, steps, detail));
    }

    private static void flushExercise(List<SportSession> out, long start, long end, int count, double sum, DayLog day, ZoneId zone) {
        if (start < 0 || count < 4 || end - start < 12 * 60_000L) return;
        // skip when overlapping a walking/running session already found
        for (SportSession s : out) {
            if (start < s.endMillis && end > s.startMillis) return;
        }
        String detail = HM.format(Instant.ofEpochMilli(start).atZone(zone)) + "–" + HM.format(Instant.ofEpochMilli(end).atZone(zone))
                + " · 平均心率 " + Math.round(sum / count) + " bpm · " + Math.round((end - start) / 60_000.0) + " 分钟";
        out.add(new SportSession(start, end, "运动", 0, detail));
    }

    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
}