package io.github.xleaptic.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * T19：未来时间样本防护（全指标统一口径）。
 *
 * <p>压力「未来桶」定位结论：各解码器（{@link PressureBigDataReply#decode}、{@link HistoryReply}、
 * {@link SerialHistory}）在解码阶段已丢弃 {@code > now} 的槽位，当前版本同步链路不会新产生未来样本；
 * 但落库（RingStore.save）与读库（RingStore.read）两处数据边界对 {@code startMillis > now} 的
 * 存量/异常样本没有任何防护，未来样本会原样进入 DayLog，并按 start 的小时分桶显示成「未来桶」。
 *
 * <p>本类提供纯函数防护，写库与读库共用同一口径：{@code startMillis > now} 一律视为未来样本；
 * 覆盖全部指标（心率 / HRV / 血氧 / 压力 / 体温 / 步数 / 睡眠）。
 */
public final class SampleTimeGuard {
    private SampleTimeGuard() {}

    /** 样本开始时间晚于 now 即属未来样本（恰为 now 的样本保留）。 */
    public static boolean isFuture(Sample sample, long nowMillis) {
        return sample != null && sample.startMillis > nowMillis;
    }

    /** 返回丢弃未来样本后的新列表（不修改入参；null/空输入返回空列表）。 */
    public static List<Sample> withoutFuture(List<Sample> samples, long nowMillis) {
        if (samples == null || samples.isEmpty()) return Collections.emptyList();
        List<Sample> kept = new ArrayList<>(samples.size());
        for (Sample s : samples) {
            if (s != null && s.startMillis <= nowMillis) kept.add(s);
        }
        return kept;
    }
}