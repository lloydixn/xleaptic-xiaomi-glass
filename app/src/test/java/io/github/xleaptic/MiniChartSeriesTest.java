package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.*;

/** MiniChartView.lineSeries 分桶取均值纯函数：空输入、桶内平均、时间升序、不补值。 */
public class MiniChartSeriesTest {

    @Test public void nullAndEmptyProduceEmptySeries() {
        assertEquals(0, MiniChartView.lineSeries(null, 30).length);
        assertEquals(0, MiniChartView.lineSeries(new float[0][], 30).length);
    }

    @Test public void averagesPointsInSameBucket() {
        float[][] pts = {
                {10f, 60f}, {20f, 70f}, {70f, 80f}
        };
        // 60min 桶：0 点桶心 30，均值 65；1 点桶心 90，值 80。
        float[][] out = MiniChartView.lineSeries(pts, 60);
        assertEquals(2, out.length);
        assertEquals(30f, out[0][0], 1e-6f);
        assertEquals(65f, out[0][1], 1e-6f);
        assertEquals(90f, out[1][0], 1e-6f);
        assertEquals(80f, out[1][1], 1e-6f);
    }

    @Test public void outputSortedByMinute() {
        float[][] pts = {{700f, 1f}, {100f, 2f}, {400f, 3f}};
        float[][] out = MiniChartView.lineSeries(pts, 30);
        for (int i = 1; i < out.length; i++) assertTrue(out[i][0] > out[i - 1][0]);
    }

    @Test public void sparsePointsUseCoarserBucketsWithoutInterpolation() {
        // 两个相隔 5 小时的点，60min 桶各自成桶，不补中间值。
        float[][] pts = {{120f, 90f}, {420f, 96f}};
        float[][] out = MiniChartView.lineSeries(pts, 60);
        assertEquals(2, out.length);
        assertEquals(90f, out[0][1], 1e-6f);
        assertEquals(96f, out[1][1], 1e-6f);
    }

    @Test public void zeroOrNegativeBucketMinutesFallsBackToThirty() {
        float[][] pts = {{10f, 50f}};
        assertEquals(1, MiniChartView.lineSeries(pts, 0).length);
        assertEquals(1, MiniChartView.lineSeries(pts, -5).length);
    }
}
