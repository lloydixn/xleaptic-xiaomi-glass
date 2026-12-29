package io.github.xleaptic;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 某一天的健康快照（v0.6）：读取 当日 + 前 2 天（不含今天，用户口径的基线窗口）的 {@link DayLog}，
 * 统一计算今日状态评分、AI 情绪估算、今日关注时刻、派生指标（里程/热量/活动得分/运动）。
 * 首页、今日状态子页与指标详情页共用，避免各自重复拼装算法。
 */
final class HealthSnapshot {
    final LocalDate date;
    final boolean loaded;
    final DayLog today;
    final List<DayLog> history;
    final TodayScore.Input input;
    final TodayScore.Result score;
    final EmotionEngine.EmotionDay emotion;
    final List<TodayMoments.Moment> moments;
    final Long steps;
    final Double distanceKm, calories;
    final int activityScore;
    final String ring;

    private HealthSnapshot(LocalDate date, boolean loaded, String ring, DayLog today, List<DayLog> history) {
        this.date = date;
        this.loaded = loaded;
        this.ring = ring;
        this.today = today;
        this.history = history;
        this.input = TodayScore.inputFor(today, history);
        this.score = TodayScore.compute(input);
        this.emotion = EmotionEngine.analyze(today, history);
        this.moments = TodayMoments.compute(today, score);
        this.steps = today == null ? null : today.steps();
        this.distanceKm = null;
        this.calories = null;
        this.activityScore = -1;
    }

    static HealthSnapshot empty(LocalDate date, String ring) {
        return new HealthSnapshot(date, false, ring, null, Collections.emptyList());
    }

    /** 在后台线程调用：读取本地数据库并计算全部派生结果。 */
    static HealthSnapshot load(RingStore db, String ring, LocalDate date, double heightCm, double weightKg) {
        String key = ring == null ? "" : ring;
        LocalDate d = date == null ? LocalDate.now() : date;
        DayLog today = key.isEmpty() ? null : db.read(key, d);
        List<DayLog> history = new ArrayList<>();
        if (!key.isEmpty()) {
            DayLog y1 = db.read(key, d.minusDays(1));
            DayLog y2 = db.read(key, d.minusDays(2));
            if (!y1.empty()) history.add(y1);
            if (!y2.empty()) history.add(y2);
        }
        HealthSnapshot s = new HealthSnapshot(d, true, key, today, history);
        return s.withProfile(heightCm, weightKg);
    }

    private HealthSnapshot(HealthSnapshot base, double heightCm, double weightKg) {
        this.date = base.date; this.loaded = base.loaded; this.ring = base.ring;
        this.today = base.today; this.history = base.history;
        this.input = base.input; this.score = base.score; this.emotion = base.emotion; this.moments = base.moments;
        this.steps = base.steps;
        Long st = base.steps;
        this.distanceKm = st == null ? null : DerivedMetrics.distanceKm(st, heightCm);
        this.calories = st == null ? null : DerivedMetrics.caloriesKcal(st, weightKg);
        this.activityScore = DerivedMetrics.activityScore(st, distanceKm, calories);
    }

    private HealthSnapshot withProfile(double heightCm, double weightKg) {
        return new HealthSnapshot(this, heightCm, weightKg);
    }

    boolean hasAnyData() { return today != null && !today.empty(); }

    Double hrvMean() { return today == null ? null : today.mean(io.github.xleaptic.protocol.Sample.HRV); }

    Double spo2Mean() { return today == null ? null : today.mean(io.github.xleaptic.protocol.Sample.SPO2); }

    Double tempMean() { return today == null ? null : today.mean(io.github.xleaptic.protocol.Sample.TEMPERATURE); }

    Double stressMean() { return today == null ? null : today.mean(io.github.xleaptic.protocol.Sample.PRESSURE); }

    Long sleepSeconds() { return today == null ? null : today.sleepingSeconds(); }

    Double restingHr() { return input.rhr; }

    List<DerivedMetrics.SportSession> sports() { return DerivedMetrics.sports(today); }
}