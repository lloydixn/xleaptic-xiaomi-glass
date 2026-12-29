package io.github.xleaptic;

import org.junit.Test;
import static org.junit.Assert.*;

/** ActivityRingsView.centerTextSize 中心数字字号纯函数：1031 / 9999 / 12345 不溢出内圈。 */
public class ActivityRingsTextTest {

    private static final float R = 100f; // 最内圈半径（px）

    @Test public void sizesPositiveForTypicalStepCounts() {
        assertTrue(ActivityRingsView.centerTextSize(R, "1031") > 0);
        assertTrue(ActivityRingsView.centerTextSize(R, "9999") > 0);
        assertTrue(ActivityRingsView.centerTextSize(R, "12345") > 0);
    }

    @Test public void longerStringDoesNotGrowLarger() {
        float four = ActivityRingsView.centerTextSize(R, "1031");
        float four2 = ActivityRingsView.centerTextSize(R, "9999");
        float five = ActivityRingsView.centerTextSize(R, "12345");
        assertEquals(four, four2, 1e-6f);       // 同为 4 位，字号一致
        assertTrue(five <= four + 1e-6f);       // 5 位不大于 4 位
    }

    @Test public void renderedWidthFitsInnerCircle() {
        float available = R * 2f * 0.78f;
        for (String value : new String[]{"1031", "9999", "12345"}) {
            float size = ActivityRingsView.centerTextSize(R, value);
            float width = size * value.length() * 0.58f;
            assertTrue(value + " 宽度 " + width + " 超过可用 " + available, width <= available + 1e-6f);
        }
    }

    @Test public void nullOrEmptyFallbackDoesNotCrash() {
        assertTrue(ActivityRingsView.centerTextSize(R, null) > 0);
        assertTrue(ActivityRingsView.centerTextSize(R, "") > 0);
        assertEquals(0f, ActivityRingsView.centerTextSize(0, "1031"), 1e-6f);
    }
}
