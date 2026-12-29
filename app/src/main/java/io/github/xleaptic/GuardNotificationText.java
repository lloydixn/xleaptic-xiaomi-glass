package io.github.xleaptic;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * T21：常驻通知（手势保活前台服务）副标题文案——戒指电量 + 最近同步时间。
 * 纯函数、可单测；只在电量/最近同步时间变化时由服务重建通知，不做轮询。
 * 文案集中在此处，UI 段若调整措辞只需改这里与单测。
 *
 * <p>taylor 方案1（2026-12-29 13:31 确认）：「电量 82% · 最近同步 07:30」；
 * 无电量「电量 --」；无同步记录「最近同步 --」。
 * taylor 定版（2026-12-29 13:52）：当天只显示 HH:mm，跨天才显示日期 MM-dd HH:mm。
 */
final class GuardNotificationText {
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter MM_DD_HH_MM = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private GuardNotificationText() {}

    /**
     * @param batteryPercent 戒指电量 0..100；未知（未连接/尚未读取）传 -1
     * @param lastSyncAt    最近一次成功同步并保存数据的时间戳（毫秒）；无记录传 <= 0
     */
    static String summary(int batteryPercent, long lastSyncAt, long nowMs, ZoneId zone) {
        String battery = "电量 " + (batteryPercent >= 0 && batteryPercent <= 100
                ? batteryPercent + "%" : "--");
        String sync = lastSyncAt <= 0 ? "最近同步 --" : "最近同步 " + stamp(lastSyncAt, nowMs, zone);
        return battery + " · " + sync;
    }

    /** 当天 HH:mm；与 now 不在同一自然日时 MM-dd HH:mm。 */
    static String stamp(long at, long nowMs, ZoneId zone) {
        ZoneId z = zone == null ? ZoneId.systemDefault() : zone;
        java.time.ZonedDateTime sync = Instant.ofEpochMilli(at).atZone(z);
        java.time.ZonedDateTime now = Instant.ofEpochMilli(nowMs).atZone(z);
        if (sync.toLocalDate().equals(now.toLocalDate())) return sync.format(HH_MM);
        return sync.format(MM_DD_HH_MM);
    }
}
