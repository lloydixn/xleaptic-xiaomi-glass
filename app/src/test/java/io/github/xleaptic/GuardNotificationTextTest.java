package io.github.xleaptic;

import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

/** T21：常驻通知副标题（戒指电量 + 最近同步时间）文案纯函数。方案1 文案由 taylor 于 2026-12-29 确认。 */
public class GuardNotificationTextTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long NOW = LocalDateTime.of(2026, 12, 29, 12, 30, 0).atZone(ZONE).toInstant().toEpochMilli();

    private static long at(int month, int day, int hour, int minute) {
        return LocalDateTime.of(2026, month, day, hour, minute, 0).atZone(ZONE).toInstant().toEpochMilli();
    }

    @Test public void summaryShowsBatteryAndSameDaySyncTime() {
        assertEquals("电量 82% · 最近同步 11:05",
                GuardNotificationText.summary(82, at(12, 29, 11, 5), NOW, ZONE));
        assertEquals("电量 0% · 最近同步 00:00",
                GuardNotificationText.summary(0, at(12, 29, 0, 0), NOW, ZONE));
        assertEquals("电量 100% · 最近同步 12:30",
                GuardNotificationText.summary(100, NOW, NOW, ZONE));
    }

    @Test public void summaryShowsDateWhenSyncWasOnAnotherDay() {
        assertEquals("电量 76% · 最近同步 12-28 22:15",
                GuardNotificationText.summary(76, at(12, 28, 22, 15), NOW, ZONE));
        assertEquals("电量 76% · 最近同步 11-30 23:59",
                GuardNotificationText.summary(76, LocalDateTime.of(2026, 11, 30, 23, 59)
                        .atZone(ZONE).toInstant().toEpochMilli(), NOW, ZONE));
    }

    @Test public void summaryHandlesUnknownBatteryOrMissingSync() {
        assertEquals("电量 -- · 最近同步 --",
                GuardNotificationText.summary(-1, 0, NOW, ZONE));
        assertEquals("电量 -- · 最近同步 11:05",
                GuardNotificationText.summary(-1, at(12, 29, 11, 5), NOW, ZONE));
        assertEquals("电量 82% · 最近同步 --",
                GuardNotificationText.summary(82, -1, NOW, ZONE));
        assertEquals("电量 -- · 最近同步 --",
                GuardNotificationText.summary(101, 0, NOW, ZONE));
    }

    @Test public void differentInputsProduceDifferentTextSoChangeDetectionWorks() {
        String a = GuardNotificationText.summary(82, at(12, 29, 11, 5), NOW, ZONE);
        String b = GuardNotificationText.summary(81, at(12, 29, 11, 5), NOW, ZONE);
        String c = GuardNotificationText.summary(82, at(12, 29, 11, 6), NOW, ZONE);
        assertNotEquals(a, b);
        assertNotEquals(a, c);
        assertEquals(a, GuardNotificationText.summary(82, at(12, 29, 11, 5), NOW, ZONE));
    }
}
