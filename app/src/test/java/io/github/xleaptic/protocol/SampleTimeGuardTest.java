package io.github.xleaptic.protocol;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** T19：未来时间样本防护（全指标统一口径；压力「未来桶」读写边界兜底）。 */
public class SampleTimeGuardTest {
    private static final long NOW = 1_800_000_000_000L;

    private static Sample sample(String metric, long startMillis) {
        return new Sample(metric, startMillis, startMillis, 42);
    }

    @Test public void startAfterNowIsFutureAndStartAtNowIsKept() {
        assertFalse(SampleTimeGuard.isFuture(sample(Sample.PRESSURE, NOW), NOW));
        assertTrue(SampleTimeGuard.isFuture(sample(Sample.PRESSURE, NOW + 1), NOW));
        assertFalse(SampleTimeGuard.isFuture(sample(Sample.PRESSURE, NOW - 1), NOW));
        assertFalse(SampleTimeGuard.isFuture(null, NOW));
    }

    @Test public void withoutFutureDropsFutureSamplesForEveryMetric() {
        String[] metrics = {Sample.HEART_RATE, Sample.HRV, Sample.SPO2, Sample.PRESSURE,
                Sample.TEMPERATURE, Sample.STEPS, Sample.STEPS_TOTAL, Sample.SLEEP};
        List<Sample> input = new ArrayList<>();
        for (String metric : metrics) {
            input.add(sample(metric, NOW - 60_000L));
            input.add(sample(metric, NOW));
            input.add(sample(metric, NOW + 60_000L));
        }
        List<Sample> kept = SampleTimeGuard.withoutFuture(input, NOW);
        assertEquals(metrics.length * 2, kept.size());
        for (Sample s : kept) assertTrue(s.startMillis <= NOW);
        assertEquals(metrics.length * 3, input.size()); // 不修改入参
    }

    @Test public void pressureFutureBucketsAreDroppedGolden() {
        // 今日 48 个 30 分钟槽（k=-26..21，覆盖 24 小时）：now 落在某个槽边界之后，k=0 槽起点 <= now、
        // k=1 槽起点 > now → 只保留 k<=0 的 27 格，未来槽（k>=1）全部丢弃，读库后不再出现「未来桶」。
        long base = NOW - NOW % 1_800_000L;
        List<Sample> day = new ArrayList<>();
        for (int k = -26; k <= 21; k++) day.add(sample(Sample.PRESSURE, base + k * 1_800_000L));
        assertEquals(48, day.size());
        List<Sample> kept = SampleTimeGuard.withoutFuture(day, NOW);
        assertEquals(27, kept.size());
        assertEquals(base - 26 * 1_800_000L, kept.get(0).startMillis);
        assertEquals(base, kept.get(kept.size() - 1).startMillis);
        for (Sample s : kept) assertTrue(s.startMillis <= NOW);
    }

    @Test public void nullAndEmptyInputsAreTolerated() {
        assertTrue(SampleTimeGuard.withoutFuture(null, NOW).isEmpty());
        assertTrue(SampleTimeGuard.withoutFuture(Collections.emptyList(), NOW).isEmpty());
        List<Sample> kept = SampleTimeGuard.withoutFuture(
                Arrays.asList(null, sample(Sample.PRESSURE, NOW)), NOW);
        assertEquals(1, kept.size());
        assertEquals(NOW, kept.get(0).startMillis);
    }
}