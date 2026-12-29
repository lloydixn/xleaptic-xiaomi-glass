package io.github.xleaptic;

import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/** Shared labels, units and formatting for the health entries on the health page and detail skeleton. */
final class HealthMetrics {
    static final String HEART_RATE = "heart_rate", HRV = "hrv", SPO2 = "spo2", PRESSURE = "pressure",
            TEMPERATURE = "temperature", SLEEP = "sleep", EMOTION = "emotion", CYCLE = "cycle",
            SPORT = "sport", STEPS = "steps", DISTANCE = "distance", CALORIES = "calories",
            ACTIVITY_SCORE = "activity_score";

    private HealthMetrics() {}

    static String label(String id) {
        switch (id == null ? "" : id) {
            case HEART_RATE: return "心率";
            case HRV: return "HRV";
            case SPO2: return "血氧";
            case PRESSURE: return "压力";
            case TEMPERATURE: return "体温";
            case SLEEP: return "睡眠";
            case EMOTION: return "情绪";
            case CYCLE: return "周期";
            case SPORT: return "运动";
            case STEPS: return "步数";
            case DISTANCE: return "里程";
            case CALORIES: return "热量";
            case ACTIVITY_SCORE: return "活动得分";
            default: return "健康详情";
        }
    }

    static String unit(String id) {
        switch (id == null ? "" : id) {
            case HEART_RATE: return "bpm";
            case HRV: return "ms";
            case SPO2: return "%";
            case TEMPERATURE: return "°C";
            case STEPS: return "步";
            default: return "";
        }
    }

    /**
     * v0.6：全部指标均已接入数据源（戒指直采 + 本地派生估算）。
     * 戒指直采：心率 / HRV / 血氧 / 压力 / 体温 / 睡眠 / 步数；
     * 本地派生：情绪（AI 估算）/ 里程与热量（步数 × 身体参数估算）/ 活动得分（三环完成度）/ 运动（步数步频 + 心率阈值检测）/
     * 周期（用户手动录入的本地记录）。见 {@link #estimated(String)} 与 {@link #sourceNote(String)}。
     */
    static boolean connected(String id) {
        switch (id == null ? "" : id) {
            case HEART_RATE:
            case HRV:
            case SPO2:
            case PRESSURE:
            case TEMPERATURE:
            case SLEEP:
            case STEPS:
            case EMOTION:
            case CYCLE:
            case SPORT:
            case DISTANCE:
            case CALORIES:
            case ACTIVITY_SCORE:
                return true;
            default:
                return false;
        }
    }

    /** 是否为本地派生/估算指标（界面需标注「估算」或「AI 估算」）。 */
    static boolean estimated(String id) {
        switch (id == null ? "" : id) {
            case EMOTION:
            case DISTANCE:
            case CALORIES:
            case ACTIVITY_SCORE:
            case SPORT:
                return true;
            default:
                return false;
        }
    }

    /** 数据来源与算法说明（详情页说明弹窗 / 卡片角标）。 */
    static String sourceNote(String id) {
        switch (id == null ? "" : id) {
            case HEART_RATE: return "戒指定时监测直接记录。";
            case HRV: return "戒指在静息/睡眠期间记录的 HRV（RMSSD），日级取均值。";
            case SPO2: return "戒指定时监测直接记录。";
            case PRESSURE: return "戒指压力记录（0–100），日级取均值、最小/最大。";
            case TEMPERATURE: return "戒指夜间睡眠期间记录的体温（°C）。";
            case SLEEP: return "戒指夜间自动记录的分期（清醒 / REM / 浅睡 / 深睡）；日级归属以醒来日期为准。";
            case STEPS: return "戒指活动记录，15 分钟分桶（或当日总数）。";
            case EMOTION: return "AI 估算：由本地 HRV、静息心率、睡眠、压力、步数按确定性公式综合推断（0–5 分），不调用网络、不造数据。";
            case DISTANCE: return "估算：步数 × 步长（0.415 × 身高）；身高体重可在「我的 · 身体参数与周期」修改。";
            case CALORIES: return "估算：步数 × 体重(kg) × 0.0005 kcal。";
            case ACTIVITY_SCORE: return "活动得分：三环完成度加权（步数 50% / 里程 25% / 热量 25%，目标 5000 步 · 3 km · 300 kcal）。";
            case SPORT: return "AI 估算：按步数分桶步频识别步行/跑步（≥13 步/分步行、≥50 步/分跑步），心率 ≥110 bpm 持续 ≥12 分钟识别为运动；戒指无踏频数据，不推断骑行。";
            case CYCLE: return "本地手动记录：上次经期开始日 + 周期长度，仅保存在本机；未录入时为空态。";
            default: return "";
        }
    }

    static String sampleMetric(String id) {
        switch (id == null ? "" : id) {
            case HEART_RATE: return Sample.HEART_RATE;
            case HRV: return Sample.HRV;
            case SPO2: return Sample.SPO2;
            case PRESSURE: return Sample.PRESSURE;
            case TEMPERATURE: return Sample.TEMPERATURE;
            case SLEEP: return Sample.SLEEP;
            case STEPS: return Sample.STEPS;
            default: return null;
        }
    }

    static String number(double d) {
        return d == Math.rint(d) ? String.valueOf(Math.round(d)) : String.format(Locale.ROOT, "%.1f", d);
    }

    static String valueWithUnit(String id, double value) {
        String unit = unit(id);
        return number(value) + (unit.isEmpty() ? "" : " " + unit);
    }

    static String duration(long seconds) {
        long minutes = Math.max(0, seconds) / 60;
        if (minutes < 60) return minutes + " 分钟";
        return minutes / 60 + " 小时 " + minutes % 60 + " 分";
    }
}