package io.github.xleaptic;

import java.time.LocalDate;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 健康指标的基线、趋势与白话解读（纯 Java、确定性、可单测）。
 * 所有数据都来自 LocalDate / DayLog / Sample 真实本地记录；基线缺失时返回「基线收集中」，不补假值。
 */
final class HealthInsight {
    static final int BASELINE_DAYS = 7;

    private HealthInsight() {}

    static final class Trend {
        final boolean hasData;
        final Double baseline;
        final double delta;
        final String arrow;   // ↑ ↓ → ·
        final String word;    // 偏高 / 接近基线 / 低于基线 / 基线收集中 ...
        final int tone;       // HealthTokens.TONE_*

        Trend(boolean hasData, Double baseline, double delta, String arrow, String word, int tone) {
            this.hasData = hasData;
            this.baseline = baseline;
            this.delta = delta;
            this.arrow = arrow;
            this.word = word;
            this.tone = tone;
        }
    }

    static final class Insight {
        final String title, body, suggestion;
        final int tone;

        Insight(String title, String body, String suggestion, int tone) {
            this.title = title;
            this.body = body;
            this.suggestion = suggestion;
            this.tone = tone;
        }
    }

    static final class SleepStats {
        long totalMs, asleepMs, deepMs, lightMs, remMs, awakeMs, unclassifiedMs;
        long firstStart = Long.MAX_VALUE, lastEnd = Long.MIN_VALUE;
        boolean classified;
        int awakenings;
        double latencyMin;
        double efficiency = -1; // 0..1，无数据为 -1

        double asleepMinutes() { return asleepMs / 60000.0; }
    }

    /** 某天某指标用于基线/趋势的日级代表值（单位与卡片一致）。 */
    static Double dailyValue(DayLog day, String id) {
        if (day == null) return null;
        switch (id == null ? "" : id) {
            case HealthMetrics.SLEEP: return TodayScore.sleepMinutes(day);
            case HealthMetrics.HEART_RATE: return positiveMean(day, Sample.HEART_RATE);
            case HealthMetrics.HRV: return positiveMean(day, Sample.HRV);
            case HealthMetrics.PRESSURE: return day.mean(Sample.PRESSURE);
            case HealthMetrics.SPO2: return positiveMean(day, Sample.SPO2);
            case HealthMetrics.TEMPERATURE: return positiveMean(day, Sample.TEMPERATURE);
            default: return null;
        }
    }

    /** 心率 / HRV / 血氧 / 体温的 0 值代表「未测到」，不能当真实读数拉低均值。 */
    private static Double positiveMean(DayLog day, String metric) {
        List<Sample> values = day.get(metric);
        double sum = 0;
        int n = 0;
        for (Sample s : values) {
            if (s.value <= 0) continue;
            sum += s.value;
            n++;
        }
        return n == 0 ? null : sum / n;
    }

    /** 历史日级均值（历史顺序无所谓，缺失值跳过）；无可用历史返回 null。 */
    static Double baseline(List<DayLog> history, String id) {
        if (history == null || history.isEmpty()) return null;
        double sum = 0;
        int n = 0;
        for (DayLog d : history) {
            Double v = dailyValue(d, id);
            if (v == null) continue;
            sum += v;
            n++;
        }
        return n == 0 ? null : sum / n;
    }

    /** 最近 window 天内该指标有记录的天数（baseline 进度用）。 */
    static int collectedDays(List<DayLog> days, String id, int window) {
        if (days == null) return 0;
        int n = 0;
        int limit = Math.min(days.size(), Math.max(0, window));
        for (int i = 0; i < limit; i++) {
            if (dailyValue(days.get(i), id) != null) n++;
        }
        return n;
    }

    static String progressText(int collected) {
        int n = Math.max(0, Math.min(BASELINE_DAYS, collected));
        return "基线收集中 · 已收集 " + n + "/" + BASELINE_DAYS + " 天";
    }

    static Trend trend(String id, Double value, Double baseline) {
        if (value == null) {
            return new Trend(false, baseline, 0, "·", "暂无数据", HealthTokens.TONE_NEUTRAL);
        }
        if (baseline == null) {
            String word;
            int tone;
            switch (id == null ? "" : id) {
                case HealthMetrics.SPO2:
                    word = value < 90 ? "偏低" : value < 95 ? "临界" : "正常";
                    tone = value < 90 ? HealthTokens.TONE_BAD : value < 95 ? HealthTokens.TONE_WARN : HealthTokens.TONE_GOOD;
                    break;
                case HealthMetrics.SLEEP:
                    word = value < 420 ? "不足" : value > 540 ? "偏长" : "充足";
                    tone = value < 420 ? HealthTokens.TONE_WARN : HealthTokens.TONE_GOOD;
                    break;
                default:
                    word = "基线收集中";
                    tone = HealthTokens.TONE_NEUTRAL;
            }
            return new Trend(true, null, 0, "·", word, tone);
        }
        double delta = value - baseline;
        switch (id == null ? "" : id) {
            case HealthMetrics.SLEEP: {
                String word = delta >= 20 ? "高于基线" : delta <= -20 ? "低于基线" : "接近基线";
                int tone = delta <= -20 ? HealthTokens.TONE_WARN : delta >= 20 ? HealthTokens.TONE_GOOD : HealthTokens.TONE_NEUTRAL;
                return new Trend(true, baseline, delta, arrow(delta, 10), word, tone);
            }
            case HealthMetrics.HEART_RATE: {
                String word = delta >= 5 ? "偏高" : delta <= -5 ? "偏低" : "接近基线";
                int tone = delta >= 5 ? HealthTokens.TONE_WARN : delta <= -5 ? HealthTokens.TONE_GOOD : HealthTokens.TONE_NEUTRAL;
                return new Trend(true, baseline, delta, arrow(delta, 1), word, tone);
            }
            case HealthMetrics.HRV: {
                double eps = Math.max(2.0, baseline * 0.05);
                String word = delta >= eps ? "高于基线" : delta <= -eps ? "低于基线" : "接近基线";
                int tone = delta >= eps ? HealthTokens.TONE_GOOD : delta <= -eps ? HealthTokens.TONE_WARN : HealthTokens.TONE_NEUTRAL;
                return new Trend(true, baseline, delta, arrow(delta, eps * 0.35), word, tone);
            }
            case HealthMetrics.PRESSURE: {
                String word = delta >= 5 ? "偏高" : delta <= -5 ? "偏低" : "接近基线";
                int tone = delta >= 5 ? HealthTokens.TONE_WARN : delta <= -5 ? HealthTokens.TONE_GOOD : HealthTokens.TONE_NEUTRAL;
                return new Trend(true, baseline, delta, arrow(delta, 0.8), word, tone);
            }
            case HealthMetrics.SPO2: {
                String word = value < 90 ? "偏低" : value < 95 ? "临界" : "正常";
                int tone = value < 90 ? HealthTokens.TONE_BAD : value < 95 ? HealthTokens.TONE_WARN : HealthTokens.TONE_GOOD;
                return new Trend(true, baseline, delta, arrow(delta, 0.2), word, tone);
            }
            case HealthMetrics.TEMPERATURE: {
                String word = delta >= 0.3 ? "偏高" : delta <= -0.3 ? "偏低" : "接近基线";
                int tone = delta >= 0.3 ? HealthTokens.TONE_WARN : delta <= -0.3 ? HealthTokens.TONE_WARN : HealthTokens.TONE_GOOD;
                return new Trend(true, baseline, delta, arrow(delta, 0.05), word, tone);
            }
            default:
                return new Trend(true, baseline, delta, arrow(delta, 0), "接近基线", HealthTokens.TONE_NEUTRAL);
        }
    }

    private static String arrow(double delta, double eps) {
        if (delta > eps) return "↑";
        if (delta < -eps) return "↓";
        return "→";
    }

    /** 带符号的偏离量短文本（温度带 ±°C，其它带单位）。 */
    static String deltaText(String id, double delta) {
        String sign = delta > 0 ? "+" : delta < 0 ? "−" : "±";
        double abs = Math.abs(delta);
        switch (id == null ? "" : id) {
            case HealthMetrics.SLEEP: return sign + Math.round(abs) + " 分钟";
            case HealthMetrics.HEART_RATE: return sign + Math.round(abs) + " bpm";
            case HealthMetrics.HRV: return sign + HealthMetrics.number(abs) + " ms";
            case HealthMetrics.PRESSURE: return sign + Math.round(abs) + " 分";
            case HealthMetrics.SPO2: return sign + String.format(Locale.ROOT, "%.1f%%", abs);
            case HealthMetrics.TEMPERATURE: return sign + String.format(Locale.ROOT, "%.1f°C", abs);
            default: return sign + HealthMetrics.number(abs);
        }
    }

    static SleepStats sleepStats(List<Sample> samples) {
        SleepStats st = new SleepStats();
        if (samples == null || samples.isEmpty()) return st;
        java.util.ArrayList<Sample> sorted = new java.util.ArrayList<>(samples);
        sorted.sort(Comparator.comparingLong(s -> s.startMillis));
        boolean sawAsleep = false;
        boolean lastAwake = false;
        long onset = Long.MIN_VALUE;
        for (Sample s : sorted) {
            long ms = Math.max(0, s.endMillis - s.startMillis);
            int stage = (int) s.value;
            if (ms > 0) {
                st.firstStart = Math.min(st.firstStart, s.startMillis);
                st.lastEnd = Math.max(st.lastEnd, s.endMillis);
            }
            if (stage == 2) { st.lightMs += ms; st.classified = true; }
            else if (stage == 3) { st.deepMs += ms; st.classified = true; }
            else if (stage == 4) { st.remMs += ms; st.classified = true; }
            else if (stage == 5) { st.awakeMs += ms; st.classified = true; }
            else st.unclassifiedMs += ms;
            if (stage == 5) {
                if (sawAsleep && !lastAwake) st.awakenings++;
                lastAwake = true;
            } else if (ms > 0) {
                if (!sawAsleep) onset = s.startMillis;
                sawAsleep = true;
                lastAwake = false;
            }
        }
        st.totalMs = st.deepMs + st.lightMs + st.remMs + st.awakeMs + st.unclassifiedMs;
        st.asleepMs = st.deepMs + st.lightMs + st.remMs + (st.classified ? 0 : st.unclassifiedMs);
        if (sawAsleep && st.firstStart != Long.MAX_VALUE && onset >= st.firstStart) {
            st.latencyMin = (onset - st.firstStart) / 60000.0;
        } else {
            st.latencyMin = 0;
        }
        long denom = st.asleepMs + st.awakeMs;
        st.efficiency = denom <= 0 ? -1 : (double) st.asleepMs / denom;
        return st;
    }

    /** 白话解读 + 可执行建议；仅作趋势参考，不作医疗诊断。 */
    static Insight insight(String id, Double value, Double baseline, Double min, Double max) {
        if (value == null) {
            return new Insight("基线收集中", "当前周期还没有该指标的本地记录，暂不生成判断。",
                    "佩戴戒指并在晨起后同步一次；连续记录 7 天后基线会更稳定，图示不会补造数据。",
                    HealthTokens.TONE_NEUTRAL);
        }
        Trend t = trend(id, value, baseline);
        switch (id == null ? "" : id) {
            case HealthMetrics.SLEEP: {
                double hours = value / 60.0;
                if (hours < 7) {
                    return new Insight("睡眠时长偏短", "本周期平均约 " + fmt1(hours) + " 小时，低于 7–9 小时参考区间"
                            + (baseline != null ? "（基线 " + fmt1(baseline / 60.0) + " 小时）" : "") + "。",
                            "今晚提前 30 分钟上床，睡前一小时减少强光与咖啡因；连续观察 3 晚趋势。", HealthTokens.TONE_WARN);
                }
                if (hours > 9) {
                    return new Insight("睡眠时长偏长", "本周期平均约 " + fmt1(hours) + " 小时，超过 9 小时参考上限。",
                            "保持固定起床时间，白天适度活动并观察白天精力变化。", HealthTokens.TONE_WARN);
                }
                return new Insight("睡眠时长充足", "本周期平均约 " + fmt1(hours) + " 小时，处于 7–9 小时参考区间。",
                        "保持规律作息；若深睡占比持续偏低，可尝试固定睡前放松流程。", HealthTokens.TONE_GOOD);
            }
            case HealthMetrics.HEART_RATE: {
                if (t.tone == HealthTokens.TONE_WARN) {
                    return new Insight("平均心率高于基线", "本周期平均 " + Math.round(value) + " bpm，较基线 "
                            + deltaText(id, t.delta) + "，可能受活动、压力或睡眠不足影响。",
                            "今天安排低强度活动与充分补水；静息状态下复测，若持续明显偏高并伴不适应咨询医生。", HealthTokens.TONE_WARN);
                }
                if (t.tone == HealthTokens.TONE_GOOD) {
                    return new Insight("心率低于基线", "本周期平均 " + Math.round(value) + " bpm，较基线 "
                            + deltaText(id, t.delta) + "，常见于休息充分或恢复较好。",
                            "保持当前节奏，继续观察静息心率与主观精力是否一致。", HealthTokens.TONE_GOOD);
                }
                return new Insight("心率平稳", "本周期平均 " + Math.round(value) + " bpm"
                        + (baseline != null ? "，接近基线 " + Math.round(baseline) + " bpm" : "") + "。",
                        "维持规律作息与适量有氧运动，继续记录趋势即可。", HealthTokens.TONE_GOOD);
            }
            case HealthMetrics.HRV: {
                if (t.tone == HealthTokens.TONE_WARN) {
                    return new Insight("HRV 低于基线", "本周期平均 " + HealthMetrics.number(value) + " ms，较基线 "
                            + deltaText(id, t.delta) + "，提示恢复可能不足或压力偏高。",
                            "今天优先保证睡眠、放慢节奏并减少高强度训练；连续偏低时多观察几日趋势。", HealthTokens.TONE_WARN);
                }
                if (t.tone == HealthTokens.TONE_GOOD) {
                    return new Insight("HRV 高于基线", "本周期平均 " + HealthMetrics.number(value) + " ms，较基线 "
                            + deltaText(id, t.delta) + "，恢复状态较好。",
                            "可在身体感觉良好时安排适量训练，继续保持规律睡眠。", HealthTokens.TONE_GOOD);
                }
                return new Insight("HRV 接近基线", "本周期平均 " + HealthMetrics.number(value) + " ms"
                        + (baseline != null ? "，基线约 " + HealthMetrics.number(baseline) + " ms" : "") + "。",
                        "保持稳定作息与放松练习，关注连续几天的变化而非单次数值。", HealthTokens.TONE_GOOD);
            }
            case HealthMetrics.PRESSURE: {
                if (value >= 75 || t.tone == HealthTokens.TONE_WARN) {
                    return new Insight("压力偏高", "本周期平均 " + Math.round(value) + " 分"
                            + (baseline != null ? "，较基线 " + deltaText(id, t.delta) : "") + "。",
                            "尝试 5 分钟慢呼吸或短暂散步，今晚提前休息并减少睡前信息刺激。", HealthTokens.TONE_WARN);
                }
                if (value < 30) {
                    return new Insight("压力较低", "本周期平均 " + Math.round(value) + " 分，处于放松区间。",
                            "状态不错，可以安排一些轻度运动或专注任务，继续保持休息节奏。", HealthTokens.TONE_GOOD);
                }
                return new Insight("压力平稳", "本周期平均 " + Math.round(value) + " 分，处于日常波动范围。",
                        "保持规律作息与适度活动，留意压力峰值出现的时间段并提前放松。", HealthTokens.TONE_GOOD);
            }
            case HealthMetrics.SPO2: {
                double lowest = min == null ? value : min;
                if (lowest < 90) {
                    return new Insight("血氧出现过低值", "本周期最低 " + HealthMetrics.number(lowest)
                            + "%，低于 90% 警戒线，请优先确认佩戴贴合度并复测。",
                            "调整戒指松紧后静坐复测；若多次低于 90% 或伴随胸闷、气短，请及时就医。", HealthTokens.TONE_BAD);
                }
                if (lowest < 95) {
                    return new Insight("血氧略低于安全区", "本周期最低 " + HealthMetrics.number(lowest)
                            + "%，处于 90–94% 临界区间，平均 " + HealthMetrics.number(value) + "%。",
                            "检查戒指是否过松、避免侧卧压迫传感器，休息后复测并观察夜间趋势。", HealthTokens.TONE_WARN);
                }
                return new Insight("血氧处于安全区", "本周期平均 " + HealthMetrics.number(value) + "%，最低 "
                        + HealthMetrics.number(lowest) + "%，保持在 95% 以上。",
                        "维持规律睡眠与通风环境；如夜间打鼾明显，可继续观察夜间最低值。", HealthTokens.TONE_GOOD);
            }
            case HealthMetrics.TEMPERATURE: {
                if (baseline == null) {
                    return new Insight("体温基线收集中", "本周期平均 " + fmt2(value) + "°C，尚无历史基线，暂不判断偏差。",
                            "夜间连续佩戴并同步，收集历史后再查看 ±°C 偏差趋势。", HealthTokens.TONE_NEUTRAL);
                }
                double dev = value - baseline;
                if (Math.abs(dev) < 0.3) {
                    return new Insight("体温接近基线", "本周期平均 " + fmt2(value) + "°C，较基线 "
                            + deltaText(id, dev) + "，处于正常波动范围。",
                            "保持规律作息；关注长期偏差趋势，不必为单次波动过度担心。", HealthTokens.TONE_GOOD);
                }
                String dir = dev > 0 ? "高于" : "低于";
                return new Insight("体温" + dir + "基线", "本周期平均 " + fmt2(value) + "°C，较基线 "
                        + deltaText(id, dev) + "。",
                        "结合睡眠、主观不适与测量时段综合判断；若持续异常或伴随不适，请使用体温计复测并咨询医生。",
                        HealthTokens.TONE_WARN);
            }
            default:
                return new Insight("趋势参考", "数据来自本地记录，仅作趋势参考。", "继续规律佩戴与同步。", HealthTokens.TONE_NEUTRAL);
        }
    }

    private static String fmt1(double v) { return String.format(Locale.ROOT, "%.1f", v); }
    private static String fmt2(double v) { return String.format(Locale.ROOT, "%.2f", v); }

    /** 周期标注。 */
    static String periodLabel(int period) {
        return period == 1 ? "近 7 天" : period == 2 ? "近 30 天" : "今日";
    }
}