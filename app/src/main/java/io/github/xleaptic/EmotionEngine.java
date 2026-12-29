package io.github.xleaptic;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * AI 情绪估算（v0.6）：完全本地、确定性 —— 同一份数据永远得到同一结果，不调用网络、不造数据。
 *
 * <p>输入全部来自戒指已同步的本地日级聚合（无独立传感器）：HRV、静息心率、睡眠时长、压力、步数。
 * 每项先折算为 [−1, 1] 的偏差 adj（相对近 2 天基线的比值或绝对阈值），再按系数加权求和，
 * 映射到 0–5 分：{@code mood = clamp(3.0 + 2.0 · Σ(cᵢ·adjᵢ)/Σcᵢ, 0, 5)}。
 * 缺失项不参与（不补 0）；整日无任何输入 → 空态（hasData=false），不显示分数。
 *
 * <p>5 态表情：开心 / 平静 / 一般 / 低落 / 烦躁（烦躁需压力显著偏高：压力 ≥ 55 或 ≥ 基线 1.3 倍，
 * 且情绪分偏低时与低落区分）。
 * 极性与 v0.7 设计一致：正向 ≥ 3.2；中立 1.8–3.2；负向 &lt; 1.8。
 * 全天分布：48 槽（每槽 30 分钟），有压力或心率样本的槽由「日内基调 + 该槽压力/心率偏差」得出，
 * 无数据的槽为 NaN（图表断开，不插值造点）。
 */
final class EmotionEngine {
    static final int SLOTS = 48;
    static final String HAPPY = "happy", CALM = "calm", NEUTRAL = "neutral", LOW = "low", IRRITABLE = "irritable";
    static final float POS_THRESHOLD = 3.2f, NEG_THRESHOLD = 1.8f;

    // 各项系数（归一化权重）
    static final double C_HRV = 0.90, C_RHR = 0.60, C_SLEEP = 0.90, C_STRESS = 0.80, C_STEPS = 0.35;

    private EmotionEngine() {}

    static final class EmotionDay {
        final boolean hasData;
        final float score;          // 0..5；无数据为 NaN
        final String face;          // happy / calm / neutral / low / irritable
        final String label;         // 开心 / 平静 / 一般 / 低落 / 烦躁
        final String polarity;      // 正向 / 中立 / 负向
        final float[] slots;        // 48 槽，NaN 表示无数据
        final String period;        // 情绪最高的时段描述，无则 ""
        final double stressAvg, stressMin, stressMax; // 0–100，无数据为 NaN
        final boolean hasStress;
        final String basis;         // 算法依据一句话
        final String note = "AI 估算 · 基于本地 HRV / 静息心率 / 睡眠 / 压力 / 步数，仅作趋势参考";

        EmotionDay(boolean hasData, float score, String face, String label, String polarity, float[] slots,
                   String period, double stressAvg, double stressMin, double stressMax, boolean hasStress, String basis) {
            this.hasData = hasData;
            this.score = score;
            this.face = face;
            this.label = label;
            this.polarity = polarity;
            this.slots = slots;
            this.period = period;
            this.stressAvg = stressAvg;
            this.stressMin = stressMin;
            this.stressMax = stressMax;
            this.hasStress = hasStress;
            this.basis = basis;
        }
    }

    static EmotionDay analyze(DayLog day, List<DayLog> history) {
        float[] slots = new float[SLOTS];
        for (int i = 0; i < SLOTS; i++) slots[i] = Float.NaN;
        if (day == null || day.empty()) {
            return new EmotionDay(false, Float.NaN, NEUTRAL, "—", "—", slots, "",
                    Double.NaN, Double.NaN, Double.NaN, false, "今日暂无本地健康数据");
        }

        TodayScore.Input in = TodayScore.inputFor(day, history);
        double sumC = 0, sumCA = 0;
        StringBuilder why = new StringBuilder();
        // HRV（相对基线）
        if (in.hrv != null && in.hrvBase != null && in.hrvBase > 0) {
            double adj = clamp((in.hrv / in.hrvBase - 1) / 0.30, -1, 1);
            sumC += C_HRV; sumCA += C_HRV * adj;
            why.append("HRV ").append(adj >= 0 ? "+" : "").append(Math.round(adj * 100)).append("% ");
        }
        // 静息心率（相对基线，越低越好）
        if (in.rhr != null && in.rhrBase != null && in.rhrBase > 0) {
            double adj = clamp(-(in.rhr - in.rhrBase) / 6.0, -1, 1);
            sumC += C_RHR; sumCA += C_RHR * adj;
            why.append("静息心率 ").append(Math.round(in.rhr)).append(" ");
        }
        // 睡眠时长
        if (in.sleepMin != null && in.sleepMin > 0) {
            double h = in.sleepMin / 60.0;
            double adj;
            if (h < 6) adj = -1;
            else if (h < 7) adj = -0.4;
            else if (h <= 9) adj = 0.7;
            else adj = 0.3;
            sumC += C_SLEEP; sumCA += C_SLEEP * adj;
            why.append("睡眠 ").append(TodayScore.hm(in.sleepMin)).append(" ");
        }
        // 压力（绝对阈值 + 相对基线）
        List<Sample> stress = day.get(Sample.PRESSURE);
        boolean hasStress = !stress.isEmpty();
        double sMin = Double.NaN, sMax = Double.NaN, sAvg = Double.NaN;
        if (hasStress) {
            double sum = 0; sMin = Double.MAX_VALUE; sMax = -Double.MAX_VALUE;
            for (Sample s : stress) { sum += s.value; sMin = Math.min(sMin, s.value); sMax = Math.max(sMax, s.value); }
            sAvg = sum / stress.size();
            double adj = clamp((40 - sAvg) / 35.0, -1, 1);
            sumC += C_STRESS; sumCA += C_STRESS * adj;
            why.append("压力 ").append(Math.round(sAvg)).append(" ");
        }
        // 步数
        if (in.steps != null) {
            double adj = clamp((in.steps - 2500) / 2500.0, -1, 1);
            sumC += C_STEPS; sumCA += C_STEPS * adj;
        }
        if (sumC == 0) {
            return new EmotionDay(false, Float.NaN, NEUTRAL, "—", "—", slots, "",
                    sAvg, sMin, sMax, hasStress, "今日暂无可用于情绪估算的数据");
        }
        double raw = 3.0 + 2.0 * (sumCA / sumC);
        float score = (float) round2(clamp(raw, 0, 5));
        boolean highStress = hasStress && (sAvg >= 55 || (in.stressBase != null && in.stressBase > 0 && sAvg / in.stressBase >= 1.3));
        String face = faceOf(score, highStress);
        String label = labelOf(face);
        String polarity = score >= POS_THRESHOLD ? "正向" : score < NEG_THRESHOLD ? "负向" : "中立";

        // 48 槽（30 分钟）：有压力或心率样本的槽才有值
        double rhrRef = in.rhr != null ? in.rhr : 65;
        double[] stSum = new double[SLOTS], hrSum = new double[SLOTS];
        int[] stN = new int[SLOTS], hrN = new int[SLOTS];
        for (Sample s : stress) {
            int slot = slotOf(s.startMillis);
            if (slot >= 0) { stSum[slot] += s.value; stN[slot]++; }
        }
        for (Sample s : day.get(Sample.HEART_RATE)) {
            int slot = slotOf(s.startMillis);
            if (slot >= 0) { hrSum[slot] += s.value; hrN[slot]++; }
        }
        int bestSlot = -1;
        float best = -1f;
        for (int i = 0; i < SLOTS; i++) {
            if (stN[i] == 0 && hrN[i] == 0) continue;
            double v = score;
            if (stN[i] > 0) {
                double slotStress = stSum[i] / stN[i];
                v += (40 - slotStress) / 35.0 * 0.9;          // 槽压力相对 40 的偏差
            }
            if (hrN[i] > 0) {
                double slotHr = hrSum[i] / hrN[i];
                v += clamp(-(slotHr - rhrRef) / 40.0, -1, 1) * 0.3; // 槽心率相对静息心率
            }
            slots[i] = (float) round2(clamp(v, 0, 5));
            if (slots[i] > best) { best = slots[i]; bestSlot = i; }
        }
        String period = bestSlot < 0 ? "" : "情绪较好时段 " + periodLabel(bestSlot);
        StringBuilder basis = new StringBuilder("AI 估算：");
        basis.append(why.toString().trim());
        if (sumC > 0) basis.append(" → ").append(Math.round(score * 10) / 10.0).append(" / 5");
        return new EmotionDay(true, score, face, label, polarity, slots, period,
                sAvg, sMin, sMax, hasStress, basis.toString());
    }

    /**
     * 对单个 48 槽数组按 24 小时（每小时 = 2 槽）取均值，缺失小时为 NaN（压力柱/情绪曲线用）。
     */
    static float[] hourly(float[] slots) {
        if (slots == null) {
            float[] none = new float[24];
            for (int h = 0; h < 24; h++) none[h] = Float.NaN;
            return none;
        }
        float[] out = new float[24];
        for (int h = 0; h < 24; h++) {
            float a = slots[h * 2], b = slots[h * 2 + 1];
            if (Float.isNaN(a) && Float.isNaN(b)) out[h] = Float.NaN;
            else if (Float.isNaN(a)) out[h] = b;
            else if (Float.isNaN(b)) out[h] = a;
            else out[h] = (a + b) / 2f;
        }
        return out;
    }

    static String faceOf(float score, boolean highStress) {
        if (score >= 3.8f) return HAPPY;
        if (score >= 3.2f) return CALM;
        if (score >= 2.4f) return NEUTRAL;
        if (highStress) return IRRITABLE;
        return LOW;
    }

    static String labelOf(String face) {
        switch (face) {
            case HAPPY: return "开心";
            case CALM: return "平静";
            case NEUTRAL: return "一般";
            case IRRITABLE: return "烦躁";
            default: return "低落";
        }
    }

    private static int slotOf(long millis) {
        int sec = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalTime().toSecondOfDay();
        int slot = sec / 1800;
        return Math.max(0, Math.min(SLOTS - 1, slot));
    }

    private static String periodLabel(int slot) {
        int h = slot / 2, m = (slot % 2) * 30;
        int end = slot / 2 + 1;
        if (slot % 2 == 1) end = h + 1;
        return String.format(Locale.ROOT, "%02d:%02d–%02d:00", h, m, Math.min(24, end));
    }

    /** 槽 → 显示时间 "HH:mm"。 */
    static String slotTime(int slot) {
        return LocalTime.of((slot / 2) % 24, (slot % 2) * 30).format(DateTimeFormatter.ofPattern("HH:mm"));
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}