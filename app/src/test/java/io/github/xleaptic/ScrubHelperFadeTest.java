package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.*;

/** ScrubHelper.fadeAlpha 淡出透明度纯函数：0→1、duration→0、clamp 边界。 */
public class ScrubHelperFadeTest {

    @Test public void alphaOneAtStartAndZeroAtEnd() {
        assertEquals(1f, ScrubHelper.fadeAlpha(0, 800), 1e-6f);
        assertEquals(0f, ScrubHelper.fadeAlpha(800, 800), 1e-6f);
        assertEquals(0.5f, ScrubHelper.fadeAlpha(400, 800), 1e-6f);
    }

    @Test public void clampsOutsideRange() {
        assertEquals(1f, ScrubHelper.fadeAlpha(-50, 800), 1e-6f);   // 负 elapsed → 不透明
        assertEquals(0f, ScrubHelper.fadeAlpha(1200, 800), 1e-6f);  // 超时 → 全透
    }

    @Test public void nonPositiveDurationIsFullyGone() {
        assertEquals(0f, ScrubHelper.fadeAlpha(0, 0), 1e-6f);
        assertEquals(0f, ScrubHelper.fadeAlpha(100, -1), 1e-6f);
    }

    @Test public void linearDecreaseMonotonic() {
        float prev = 1f;
        for (long t = 0; t <= 800; t += 100) {
            float a = ScrubHelper.fadeAlpha(t, 800);
            assertTrue(a <= prev + 1e-6f);
            prev = a;
        }
    }
}
