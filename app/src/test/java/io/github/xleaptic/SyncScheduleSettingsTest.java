package io.github.xleaptic;

import org.junit.Test;

import java.util.Calendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SyncScheduleSettingsTest {
    @Test public void axisMapsNoonToNextNoon() {
        assertEquals(0, SyncScheduleSettings.axisOfClockHour(12));
        assertEquals(11, SyncScheduleSettings.axisOfClockHour(23));
        assertEquals(12, SyncScheduleSettings.axisOfClockHour(0));
        assertEquals(19, SyncScheduleSettings.axisOfClockHour(7));
        assertEquals(23, SyncScheduleSettings.axisOfClockHour(11));
        assertEquals(12, SyncScheduleSettings.clockHourOfAxis(0));
        assertEquals(12, SyncScheduleSettings.clockHourOfAxis(24));
        assertEquals(7, SyncScheduleSettings.clockHourOfAxis(19));
    }

    @Test public void defaultsMatchDocumentedChoice() {
        assertEquals(23, SyncScheduleSettings.DEFAULT_NIGHT_START_HOUR);
        assertEquals(7, SyncScheduleSettings.DEFAULT_NIGHT_END_HOUR);
        assertEquals(11, SyncScheduleSettings.defaultStartAxis());
        assertEquals(19, SyncScheduleSettings.defaultEndAxis());
    }

    @Test public void nightWindowWrapsMidnightDefault23to7() {
        int s = SyncScheduleSettings.defaultStartAxis();
        int e = SyncScheduleSettings.defaultEndAxis();
        assertTrue(inNight(23, 0, s, e));
        assertTrue(inNight(0, 0, s, e));
        assertTrue(inNight(6, 59, s, e));
        assertFalse(inNight(7, 0, s, e));
        assertFalse(inNight(12, 0, s, e));
        assertFalse(inNight(22, 59, s, e));
    }

    @Test public void customEndIsHonoredAcrossMidnight() {
        // 22:00 -> next day 09:00
        int s = SyncScheduleSettings.axisOfClockHour(22);
        int e = SyncScheduleSettings.axisOfClockHour(9);
        assertTrue(inNight(22, 0, s, e));
        assertTrue(inNight(3, 30, s, e));
        assertTrue(inNight(8, 59, s, e));
        assertFalse(inNight(9, 0, s, e));
        assertFalse(inNight(21, 0, s, e));
        // 01:00 -> 05:00, both after midnight
        s = SyncScheduleSettings.axisOfClockHour(1);
        e = SyncScheduleSettings.axisOfClockHour(5);
        assertFalse(inNight(0, 30, s, e));
        assertTrue(inNight(1, 0, s, e));
        assertFalse(inNight(5, 0, s, e));
        assertFalse(inNight(23, 0, s, e));
    }

    @Test public void windowMayEndAtNextNoonOrStartAtNoon() {
        int s = SyncScheduleSettings.axisOfClockHour(20);
        assertTrue(inNight(11, 59, s, 24));
        assertFalse(inNight(12, 0, s, 24));
        assertFalse(inNight(19, 0, s, 24));
        int e = SyncScheduleSettings.axisOfClockHour(15);
        assertTrue(inNight(12, 0, 0, e));
        assertTrue(inNight(14, 59, 0, e));
        assertFalse(inNight(15, 0, 0, e));
        assertFalse(inNight(11, 0, 0, e));
    }

    @Test public void thumbsKeepOneHourGapAndDoNotCross() {
        assertEquals(18, SyncScheduleSettings.clampStartDrag(22, 19));
        assertEquals(5, SyncScheduleSettings.clampStartDrag(5, 19));
        assertEquals(0, SyncScheduleSettings.clampStartDrag(-3, 19));
        assertEquals(12, SyncScheduleSettings.clampEndDrag(3, 11));
        assertEquals(24, SyncScheduleSettings.clampEndDrag(30, 11));
        int[] n = SyncScheduleSettings.normalize(20, 19);
        assertEquals(18, n[0]);
        assertEquals(19, n[1]);
        n = SyncScheduleSettings.normalize(-1, 25);
        assertEquals(0, n[0]);
        assertEquals(24, n[1]);
    }

    @Test public void labelsMarkNextDay() {
        assertEquals("23:00", SyncScheduleSettings.axisLabel(11));
        assertEquals("次日 07:00", SyncScheduleSettings.axisLabel(19));
        assertEquals("次日 12:00", SyncScheduleSettings.axisLabel(24));
        assertEquals("12:00", SyncScheduleSettings.axisLabel(0));
    }

    @Test public void alarmUsesCustomEnd() {
        Calendar now = Calendar.getInstance();
        now.set(2026, Calendar.DECEMBER, 29, 8, 30, 0);
        now.set(Calendar.MILLISECOND, 0);
        // Window 23:00 -> 09:00: at 08:30 the next boundary is the custom end 09:00 today.
        long next = SyncScheduleAlarms.nextBoundaryForHours(23, 9, now.getTimeInMillis());
        Calendar expect = (Calendar) now.clone();
        expect.set(Calendar.HOUR_OF_DAY, 9);
        expect.set(Calendar.MINUTE, 0);
        assertEquals(expect.getTimeInMillis(), next);
        // Fixed old end 07:00 would already have passed; next would be 23:00.
        long old = SyncScheduleAlarms.nextBoundaryForHours(23, 7, now.getTimeInMillis());
        Calendar expectOld = (Calendar) now.clone();
        expectOld.set(Calendar.HOUR_OF_DAY, 23);
        expectOld.set(Calendar.MINUTE, 0);
        assertEquals(expectOld.getTimeInMillis(), old);
    }

    private static boolean inNight(int hour, int minute, int startAxis, int endAxis) {
        return SyncScheduleSettings.inWindowAxis(startAxis, endAxis, hour, minute);
    }
}
