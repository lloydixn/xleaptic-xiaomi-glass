package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GlassesModeTest {
    @Test public void recognisesXiaomiAiGlassesNames() {
        assertTrue(GlassesMode.isGlassesName("小米 AI 眼镜"));
        assertTrue(GlassesMode.isGlassesName("小米AI眼镜 Pro"));
        assertTrue(GlassesMode.isGlassesName("Xiaomi AI Glasses"));
        assertTrue(GlassesMode.isGlassesName("Xiaomi AI Glasses Pro"));
        assertTrue(GlassesMode.isGlassesName("O95"));
        assertTrue(GlassesMode.isGlassesName("662D"));
    }

    @Test public void doesNotMatchOtherBluetoothDevices() {
        assertFalse(GlassesMode.isGlassesName(null));
        assertFalse(GlassesMode.isGlassesName(""));
        assertFalse(GlassesMode.isGlassesName("Mi Band 8"));
        assertFalse(GlassesMode.isGlassesName("Leaptic Ring"));
        assertFalse(GlassesMode.isGlassesName("Redmi Buds 6"));
    }
}