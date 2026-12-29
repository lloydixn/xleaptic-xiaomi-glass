package io.github.xleaptic;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 今日状态评分（v0.6）：多数据综合评分，纯 Java、确定性、可单元测试。
 *
 * <p>结构借鉴（非算术平均）：
 * <ul>
 *   <li><b>EffortSignal Readiness</b>（https://effortsignal.com/learn/readiness/）：</li>
 *   <ul>
 *     <li>加权几何平均 {@code exp(Σ wᵢ·ln sᵢ / Σ wᵢ)}，低分项被放大；缺失项不补中性值，按可用权重重归一；</li>
 *     <li>门槛：可用权重 ≥ 0.65，且必须含生理项（HRV 或静息心率）；</li>
 *     <li>HRV 取自然对数后算 z；HRV 分段映射 (−2.5,10)(−2,28)(−1.5,48)(−1,68)(−0.5,82)(0,90)(0.5,95)，</li>
 *     <li>静息心率反向映射 (−0.5,95)(0,90)(0.5,82)(1,68)(1.5,48)(2,28)(2.5,10)，超出端点 clamp。</li>
 *   </ul>
 *   <li><b>Open Wearables 0.11 开源算法</b>（MIT，the-momentum/open-wearables，tag 0.11.0，提交
 *       61744bf 移除前）：{@code backend/app/algorithms/sleep.py} 的 {@code _score_duration_hours}：
 *       7–9h 满分，不足 7h 用 k=−1.5 / midpoint=5.0 / anchor=7.0 的缩放 sigmoid，超过 9h 用
 *       k=0.8 / midpoint=11.0 / anchor=9.0，过睡下限 50 分。{@code scoring_primitives.py} 的
 *       {@code score_sigmoid} 原样移植。</li>
 *   <li><b>Summit Recovery</b>（https://projectsummit.app/blog/own-recovery-sleep-engine）：
 *       次要项封顶——最低血氧 &lt; 90% 总分封顶 55，90–93% 封顶 75；体温偏离基线 ≥ 0.5°C 封顶 75。</li>
 * </ul>
 *
 * <p>用户硬口径（覆盖上游基线窗口）：基线 = 最近 2 天（不含今天）的日级均值；不足 2 天用已有天数
 * （基线仍可用，标记依据天数）；无历史则该生理项「校准中」。由于窗口仅 2 天，MAD 不稳定，HRV 的
 * ln 尺度下限取 0.10（EffortSignal 为 0.05），静息心率尺度下限取 2.0 bpm（EffortSignal 为 1.5），
 * 避免对短期波动过度反应——均作为显式常量记录在下方。
 *
 * <p>权重（合计 1.0，相对 EffortSignal 的 HRV .35 / RHR .15 / 睡眠 .30 / 负荷 .20 做了本地化：
 * 用活动替代负荷，并把 0.10 分给压力）：HRV .30 / 静息心率 .15 / 睡眠 .30 / 活动 .15 / 压力 .10。
 *
 * <p>仅用于观察个人趋势，不作医疗诊断。
 */
final class TodayScore {
    static final double W_HRV = 0.30, W_RHR = 0.15, W_SLEEP = 0.30, W_ACTIVITY = 0.15, W_STRESS = 0.10;
    static final double MIN_AVAILABLE_WEIGHT = 0.65;
    static final int WEIGHTED_FACTORS = 5;
    static final int STEPS_TARGET = 5000;

    /** HRV：日间对数变化 z 的尺度下限（EffortSignal floor 0.05，2 天窗口放宽到 0.10）。 */
    static final double HRV_LOG_SCALE = 0.10;
    /** 静息心率：z 的尺度下限（bpm，EffortSignal floor 1.5，2 天窗口放宽到 2.0）。 */
    static final double RHR_SCALE_BPM = 2.0;
    static final double Z_MIN = -2.5, Z_MAX = 2.5;

    static final double[] HRV_Z = {-2.5, -2.0, -1.5, -1.0, -0.5, 0.0, 0.5};
    static final double[] HRV_S = {10, 28, 48, 68, 82, 90, 95};
    static final double[] RHR_Z = {-0.5, 0.0, 0.5, 1.0, 1.5, 2.0, 2.5};
    static final double[] RHR_S = {95, 90, 82, 68, 48, 28, 10};
    /** 活动：步数完成度 ratio → 分数（分段线性，Rest day 给 30 分地板，避免休息日被几何平均压到 0）。 */
    static final double[] ACT_R = {0.0, 0.25, 0.5, 0.75, 1.0, 1.2};
    static final double[] ACT_S = {30, 45, 62, 80, 95, 100};
    /** 压力：今日/基线 比值 → 分数（越低越好，分段线性）。 */
    static final double[] STRESS_R = {0.60, 0.85, 1.00, 1.15, 1.30, 1.50, 1.80, 2.20};
    static final double[] STRESS_S = {100, 95, 90, 82, 68, 48, 28, 10};

    static final int CAP_SPO2_LOW = 55, CAP_SPO2_MID = 75, CAP_TEMP = 75;

    private TodayScore() {}

    /** 评分输入：今日日级聚合 + 最近 2 天（不含今天）日级均值基线。任何字段可为 null（缺项）。 */
    static final class Input {
        Double hrv, rhr, sleepMin, steps, stress, spo2Min, temp;
        Double hrvBase, rhrBase, stressBase, tempBase;
        Double sleepBase;       // 仅用于展示
        int baseDays;           // 参与基线计算的历史天数（0..2）
    }

    /** 单个评分构成项。{@code score < 0} 表示未参与计算（缺失/校准中）。 */
    static final class Factor {
        final String id, label, raw, baseline, status, note;
        final int score;
        final double weight;
        final boolean available;

        Factor(String id, String label, String raw, String baseline, int score, double weight,
               boolean available, String status, String note) {
            this.id = id;
            this.label = label;
            this.raw = raw;
            this.baseline = baseline;
            this.score = score;
            this.weight = weight;
            this.available = available;
            this.status = status;
            this.note = note;
        }
    }

    static final class Result {
        final boolean hasScore, calibrating;
        final int total;
        final String grade, summary, note;
        final double coverage;
        final int available;
        final List<Factor> factors;
        final String capNote;

        Result(boolean hasScore, boolean calibrating, int total, String grade, String summary, String note,
               double coverage, int available, List<Factor> factors, String capNote) {
            this.hasScore = hasScore;
            this.calibrating = calibrating;
            this.total = total;
            this.grade = grade;
            this.summary = summary;
            this.note = note;
            this.coverage = coverage;
            this.available = available;
            this.factors = Collections.unmodifiableList(factors);
            this.capNote = capNote;
        }

        /** 依据完整度文案，如「依据 4/5 · 权重覆盖 85%」。 */
        String evidenceText() {
            return "依据 " + available + "/" + WEIGHTED_FACTORS + " · 权重覆盖 " + Math.round(coverage * 100) + "%";
        }
    }

    // ---- 日级聚合（与 DayLog 对接） ----

    static Double restingHeartRate(DayLog day) {
        if (day == null) return null;
        Double sleeping = day.sleepingHeartRate(day.get(Sample.HEART_RATE));
        if (sleeping != null) return sleeping;
        List<Sample> hr = day.get(Sample.HEART_RATE);
        if (hr.isEmpty()) return null;
        List<Double> values = new ArrayList<>();
        for (Sample s : hr) values.add(s.value);
        Collections.sort(values);
        int take = Math.max(1, values.size() / 10);
        double sum = 0;
        for (int i = 0; i < take; i++) sum += values.get(i);
        return sum / take;
    }

    static Double sleepMinutes(DayLog day) {
        if (day == null) return null;
        Long seconds = day.sleepingSeconds();
        return seconds == null ? null : seconds / 60.0;
    }

    static Double spo2Min(DayLog day) {
        if (day == null) return null;
        List<Sample> list = day.get(Sample.SPO2);
        if (list.isEmpty()) return null;
        double min = Double.MAX_VALUE;
        for (Sample s : list) min = Math.min(min, s.value);
        return min;
    }

    static Double stepsOf(DayLog day) {
        if (day == null) return null;
        Long steps = day.steps();
        return steps == null ? null : steps.doubleValue();
    }

    static Input inputFor(DayLog today, List<DayLog> history) {
        Input in = new Input();
        if (today != null) {
            in.hrv = today.mean(Sample.HRV);
            in.rhr = restingHeartRate(today);
            in.sleepMin = sleepMinutes(today);
            in.steps = stepsOf(today);
            in.stress = today.mean(Sample.PRESSURE);
            in.spo2Min = spo2Min(today);
            in.temp = today.mean(Sample.TEMPERATURE);
        }
        List<DayLog> days = history == null ? Collections.emptyList() : history;
        int used = 0;
        double hrv = 0, rhr = 0, stress = 0, temp = 0, sleep = 0;
        int hrvN = 0, rhrN = 0, stressN = 0, tempN = 0, sleepN = 0;
        for (DayLog d : days) {
            if (d == null || d.empty()) continue;
            used++;
            Double h = d.mean(Sample.HRV);
            if (h != null) { hrv += h; hrvN++; }
            Double r = restingHeartRate(d);
            if (r != null) { rhr += r; rhrN++; }
            Double st = d.mean(Sample.PRESSURE);
            if (st != null) { stress += st; stressN++; }
            Double t = d.mean(Sample.TEMPERATURE);
            if (t != null) { temp += t; tempN++; }
            Double sl = sleepMinutes(d);
            if (sl != null) { sleep += sl; sleepN++; }
        }
        in.baseDays = used;
        in.hrvBase = hrvN > 0 ? hrv / hrvN : null;
        in.rhrBase = rhrN > 0 ? rhr / rhrN : null;
        in.stressBase = stressN > 0 ? stress / stressN : null;
        in.tempBase = tempN > 0 ? temp / tempN : null;
        in.sleepBase = sleepN > 0 ? sleep / sleepN : null;
        return in;
    }

    // ---- 计算 ----

    static Result compute(Input in) {
        List<Factor> factors = new ArrayList<>();
        boolean physio = false;
        boolean hrvAvail = in.hrv != null && in.hrv > 0 && in.hrvBase != null && in.hrvBase > 0;
        boolean rhrAvail = in.rhr != null && in.rhr > 0 && in.rhrBase != null && in.rhrBase > 0;

        // 1) HRV：ln 后 z，分段线性映射
        if (hrvAvail) {
            double z = clamp(Math.log(in.hrv / in.hrvBase) / HRV_LOG_SCALE, Z_MIN, Z_MAX);
            int s = (int) Math.round(piecewise(HRV_Z, HRV_S, z));
            String st = z >= 0.3 ? "高于基线" : z <= -0.3 ? "低于基线" : "接近基线";
            factors.add(new Factor("hrv", "HRV", fmt(in.hrv) + " ms", fmt(in.hrvBase) + " ms", s, W_HRV, true, st,
                    "ln(" + fmt(in.hrv) + "/" + fmt(in.hrvBase) + ") ÷ " + fmt(HRV_LOG_SCALE) + " = z " + fmt1(z)));
            physio = true;
        } else {
            String note = in.hrv == null || in.hrv <= 0 ? "今日无 HRV 记录"
                    : "近 2 天无 HRV，基线校准中（已有 " + in.baseDays + " 天历史）";
            factors.add(new Factor("hrv", "HRV", in.hrv == null ? "—" : fmt(in.hrv) + " ms",
                    "—", -1, W_HRV, false, in.hrv == null ? "缺失" : "校准中", note));
        }

        // 2) 静息心率：bpm z（反向）
        if (rhrAvail) {
            double z = clamp((in.rhr - in.rhrBase) / RHR_SCALE_BPM, Z_MIN, Z_MAX);
            int s = (int) Math.round(piecewise(RHR_Z, RHR_S, z));
            String st = z >= 0.5 ? "偏高" : z <= -0.5 ? "低于基线" : "稳定";
            factors.add(new Factor("rhr", "静息心率", fmt(in.rhr) + " bpm", fmt(in.rhrBase) + " bpm", s, W_RHR, true, st,
                    "(" + fmt(in.rhr) + "−" + fmt(in.rhrBase) + ") ÷ " + fmt(RHR_SCALE_BPM) + " = z " + fmt1(z) + "（反向映射）"));
            physio = true;
        } else {
            String note = in.rhr == null || in.rhr <= 0 ? "今日无心率记录"
                    : "近 2 天无静息心率，基线校准中（已有 " + in.baseDays + " 天历史）";
            factors.add(new Factor("rhr", "静息心率", in.rhr == null ? "—" : fmt(in.rhr) + " bpm",
                    "—", -1, W_RHR, false, in.rhr == null ? "缺失" : "校准中", note));
        }

        // 3) 睡眠：Open Wearables _score_duration_hours
        if (in.sleepMin != null && in.sleepMin > 0) {
            double hours = Math.min(24, in.sleepMin / 60.0);
            int s = sleepDurationScore(hours);
            String st = hours < 7 ? "不足" : hours <= 9 ? "充足" : "偏长";
            factors.add(new Factor("sleep", "睡眠", hm(in.sleepMin), "目标 7–9h", s, W_SLEEP, true, st,
                    "Open Wearables 时长 sigmoid（7–9h 满分，过睡下限 50）"));
        } else {
            factors.add(new Factor("sleep", "睡眠", "—", "目标 7–9h", -1, W_SLEEP, false, "缺失", "昨夜无睡眠记录"));
        }

        // 4) 活动：步数完成度
        if (in.steps != null && in.steps >= 0) {
            double ratio = in.steps / STEPS_TARGET;
            int s = (int) Math.round(piecewise(ACT_R, ACT_S, Math.min(ratio, ACT_R[ACT_R.length - 1])));
            String st = ratio >= 1 ? "已达标" : ratio >= 0.5 ? "进行中" : "偏少";
            factors.add(new Factor("activity", "活动", Math.round(in.steps) + " 步", "目标 " + STEPS_TARGET + " 步",
                    s, W_ACTIVITY, true, st, "完成度 " + Math.round(ratio * 100) + "% → 分段映射"));
        } else {
            factors.add(new Factor("activity", "活动", "—", "目标 " + STEPS_TARGET + " 步", -1, W_ACTIVITY, false, "缺失", "今日无步数记录"));
        }

        // 5) 压力：今日/基线比值（越低越好）
        if (in.stress != null && in.stressBase != null && in.stressBase > 0) {
            double ratio = clamp(in.stress / in.stressBase, STRESS_R[0], STRESS_R[STRESS_R.length - 1]);
            int s = (int) Math.round(piecewise(STRESS_R, STRESS_S, ratio));
            String st = ratio <= 0.85 ? "低于基线" : ratio >= 1.15 ? "高于基线" : "接近基线";
            factors.add(new Factor("stress", "压力", fmt(in.stress), fmt(in.stressBase) + "（基线）", s, W_STRESS, true, st,
                    "比值 " + fmt2(in.stress / in.stressBase) + " → 分段映射（越低越好）"));
        } else {
            String note = in.stress == null ? "今日无压力记录"
                    : "近 2 天无压力，基线校准中（已有 " + in.baseDays + " 天历史）";
            factors.add(new Factor("stress", "压力", in.stress == null ? "—" : fmt(in.stress), "—", -1, W_STRESS, false,
                    in.stress == null ? "缺失" : "校准中", note));
        }

        double availWeight = 0;
        double lnSum = 0;
        int availCount = 0;
        for (Factor f : factors) {
            if (f.available) {
                availWeight += f.weight;
                availCount++;
                lnSum += f.weight * Math.log(Math.max(1, Math.min(100, f.score)));
            }
        }

        // 血氧 / 体温封顶（Summit Recovery 次要项封顶思路）
        int cap = 100;
        String capNote = null;
        if (in.spo2Min != null) {
            if (in.spo2Min < 90) { cap = Math.min(cap, CAP_SPO2_LOW); capNote = "最低血氧 " + fmt(in.spo2Min) + "% → 总分封顶 " + CAP_SPO2_LOW; }
            else if (in.spo2Min < 94) { cap = Math.min(cap, CAP_SPO2_MID); capNote = "最低血氧 " + fmt(in.spo2Min) + "% → 总分封顶 " + CAP_SPO2_MID; }
        }
        if (in.temp != null && in.tempBase != null) {
            double dev = Math.abs(in.temp - in.tempBase);
            if (dev >= 0.5) {
                cap = Math.min(cap, CAP_TEMP);
                capNote = (capNote == null ? "" : capNote + "；") + "体温偏离基线 " + fmt(dev) + "°C → 总分封顶 " + CAP_TEMP;
            }
        }

        if (availWeight < MIN_AVAILABLE_WEIGHT || !physio) {
            boolean anyData = availCount > 0 || in.spo2Min != null || in.temp != null;
            String why;
            if (availCount == 0) why = "今日暂无可用健康数据，同步戒指后生成评分";
            else if (!physio) why = "校准中：需要 HRV 或静息心率的近 2 天基线（当前权重覆盖 " + Math.round(availWeight * 100) + "%）";
            else why = "校准中：可用权重 " + Math.round(availWeight * 100) + "% 低于 65%，需要更多同步数据";
            return new Result(false, anyData, -1, anyData ? "校准中" : "暂无数据", why,
                    "仅用于观察个人趋势，不作医疗诊断", availWeight, availCount, factors, capNote);
        }

        double geo = Math.exp(lnSum / availWeight);
        int total = (int) Math.floor(geo + 0.5);
        total = Math.max(0, Math.min(100, Math.min(total, cap)));
        String grade = gradeOf(total);
        String summary = summaryOf(in, total);
        return new Result(true, false, total, grade, summary,
                "仅用于观察个人趋势，不作医疗诊断", availWeight, availCount, factors, capNote);
    }

    /** 缩放 sigmoid，移植自 Open Wearables backend/app/algorithms/scoring_primitives.py#score_sigmoid。 */
    static double scoreSigmoid(double x, double k, double base, double midpoint, double anchor) {
        double maxExp = 709.0;
        double numerator = 1 + Math.exp(Math.min(maxExp, k * (anchor - midpoint)));
        double denominator = 1 + Math.exp(Math.min(maxExp, k * (x - midpoint)));
        return base * numerator / denominator;
    }

    /** Open Wearables backend/app/algorithms/sleep.py#_score_duration_hours。 */
    static int sleepDurationScore(double hours) {
        if (hours >= 7.0 && hours <= 9.0) return 100;
        if (hours < 7.0) {
            double raw = scoreSigmoid(hours, -1.5, 100, 5.0, 7.0);
            return (int) Math.max(0, Math.min(100, raw));
        }
        int floor = 50;
        double raw = Math.min(100, (int) scoreSigmoid(hours, 0.8, 100, 11.0, 9.0));
        return (int) Math.max(floor, raw);
    }

    static String gradeOf(int total) {
        if (total >= 85) return "状态很好";
        if (total >= 70) return "状态不错";
        if (total >= 55) return "一般";
        if (total >= 40) return "需要歇一歇";
        return "需要充分休息";
    }

    private static String summaryOf(Input in, int total) {
        List<String> parts = new ArrayList<>();
        if (in.sleepMin != null && in.sleepMin > 0) parts.add("昨晚睡了 " + hm(in.sleepMin));
        if (in.hrv != null && in.hrvBase != null && in.hrvBase > 0) {
            double z = Math.log(in.hrv / in.hrvBase) / HRV_LOG_SCALE;
            parts.add(z >= 0.3 ? "HRV 高于基线" : z <= -0.3 ? "HRV 低于基线" : "HRV 接近基线");
        }
        if (in.rhr != null && in.rhrBase != null && in.rhrBase > 0) {
            double z = (in.rhr - in.rhrBase) / RHR_SCALE_BPM;
            parts.add(z >= 0.5 ? "静息心率偏高" : z <= -0.5 ? "静息心率低于基线" : "静息心率 " + fmt(in.rhr));
        }
        if (total < 55 && parts.isEmpty()) parts.add("同步更多数据后可看到完整依据");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size() && i < 4; i++) {
            if (i > 0) sb.append(" · ");
            sb.append(parts.get(i));
        }
        return sb.length() == 0 ? "仅用于观察个人趋势" : sb.toString();
    }

    // ---- 数学工具 ----

    static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** 分段线性插值，端点外 clamp。xs 必须升序。 */
    static double piecewise(double[] xs, double[] ys, double x) {
        if (x <= xs[0]) return ys[0];
        int last = xs.length - 1;
        if (x >= xs[last]) return ys[last];
        for (int i = 1; i <= last; i++) {
            if (x <= xs[i]) {
                double t = (x - xs[i - 1]) / (xs[i] - xs[i - 1]);
                return ys[i - 1] + t * (ys[i] - ys[i - 1]);
            }
        }
        return ys[last];
    }

    /** 单因素原始分（供单测与外部展示）：type = hrv/rhr/activity/stress。 */
    static double rawScore(String type, double zOrRatio) {
        switch (type) {
            case "hrv": return piecewise(HRV_Z, HRV_S, clamp(zOrRatio, Z_MIN, Z_MAX));
            case "rhr": return piecewise(RHR_Z, RHR_S, clamp(zOrRatio, Z_MIN, Z_MAX));
            case "activity": return piecewise(ACT_R, ACT_S, clamp(zOrRatio, ACT_R[0], ACT_R[ACT_R.length - 1]));
            case "stress": return piecewise(STRESS_R, STRESS_S, clamp(zOrRatio, STRESS_R[0], STRESS_R[STRESS_R.length - 1]));
            default: return 0;
        }
    }

    /** 几何平均（加权），供单测直接验证：score 列表与权重一一对应。 */
    static double geometricMean(double[] scores, double[] weights) {
        double w = 0, sum = 0;
        for (int i = 0; i < scores.length; i++) {
            w += weights[i];
            sum += weights[i] * Math.log(Math.max(1, Math.min(100, scores[i])));
        }
        return w == 0 ? 0 : Math.exp(sum / w);
    }

    static String fmt(double v) {
        return Math.abs(v - Math.rint(v)) < 0.05 ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
    }

    static String fmt1(double v) { return String.format(Locale.ROOT, "%.2f", v); }

    static String fmt2(double v) { return String.format(Locale.ROOT, "%.2f", v); }

    /** 分钟 → "7h36m"。 */
    static String hm(double minutes) {
        int m = (int) Math.round(Math.max(0, minutes));
        int h = m / 60, r = m % 60;
        return h > 0 ? h + "h" + (r < 10 ? "0" : "") + r + "m" : r + "m";
    }
}