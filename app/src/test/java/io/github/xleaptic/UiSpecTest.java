package io.github.xleaptic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** T12：锁定已确认预览 / T11 规格中的固定数值，防止后续改动漂移。 */
public class UiSpecTest {

    @Test public void dialogAndMonitoringRowsMatchSpec() {
        assertEquals(28, UiSpec.DIALOG_RADIUS_DP);
        assertEquals(56, UiSpec.MONITOR_ROW_HEIGHT_DP);
        assertEquals(22, UiSpec.MONITOR_ICON_DP);
        assertEquals(15, UiSpec.MONITOR_TITLE_SP);
        assertEquals(12, UiSpec.MONITOR_SUB_SP);
    }

    @Test public void inputFieldsMatchSpec() {
        assertEquals(6, UiSpec.INPUT_LABEL_GAP_DP);
        assertEquals(13, UiSpec.INPUT_LABEL_SP);
        assertEquals(48, UiSpec.INPUT_HEIGHT_DP);
        assertEquals(12, UiSpec.INPUT_RADIUS_DP);
    }

    @Test public void motionDurationsStayWithin180To260ms() {
        assertTrue(UiSpec.MOTION_MIN_MS >= 180);
        assertTrue(UiSpec.MOTION_MIN_MS <= UiSpec.MOTION_FAST_MS);
        assertTrue(UiSpec.MOTION_FAST_MS <= UiSpec.MOTION_MS);
        assertTrue(UiSpec.MOTION_MS <= UiSpec.MOTION_MAX_MS);
        assertEquals(260, UiSpec.MOTION_MAX_MS);
    }

    @Test public void iconStrokeAndHeroScoreAreBoldAsSpecified() {
        assertTrue(UiSpec.ICON_STROKE >= 2.2f);
        assertTrue(UiSpec.HERO_SCORE_RATIO >= 0.36f);
    }
}