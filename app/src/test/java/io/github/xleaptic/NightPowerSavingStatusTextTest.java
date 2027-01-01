
package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NightPowerSavingStatusTextTest {

    @Test public void showsNightSavingAndDefaultResumeTime() {
        int end = SyncScheduleSettings.defaultEndAxis();
        assertEquals("夜间省电中 · 次日 07:00 恢复",
                NightPowerSaving.myPageNightStatus(true, false, false, end));
    }

    @Test public void showsCustomEndBeforeAndAfterMidnight() {
        // axis 10 = 22:00 (before midnight), axis 22 = 次日 10:00, axis 24 = 次日 12:00
        assertEquals("夜间省电中 · 22:00 恢复",
                NightPowerSaving.myPageNightStatus(true, false, false, 10));
        assertEquals("夜间省电中 · 次日 10:00 恢复",
                NightPowerSaving.myPageNightStatus(true, false, false, 22));
        assertEquals("夜间省电中 · 次日 12:00 恢复",
                NightPowerSaving.myPageNightStatus(true, false, false, 24));
    }

    @Test public void keepsExistingStatusOutsideNightSavingOrWhenLinked() {
        int end = SyncScheduleSettings.defaultEndAxis();
        assertNull(NightPowerSaving.myPageNightStatus(false, false, false, end));
        assertNull(NightPowerSaving.myPageNightStatus(true, true, false, end));
        assertNull(NightPowerSaving.myPageNightStatus(true, false, true, end));
    }

    @Test public void noteExplainsDoubleTapWithoutClaimingReconnect() {
        String note = NightPowerSaving.myPageNightNote();
        assertTrue(note.contains("不是蓝牙故障"));
        assertTrue(note.contains("双击戒指可以唤醒戒指本身"));
        assertTrue(note.contains("也不会因此重新连接"));
    }
}
