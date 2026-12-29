package io.github.xleaptic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class KeepAliveGuideTest {
    @Test public void detectsXiaomiHyperOsMiuiAndNonXiaomi() {
        assertTrue(KeepAliveGuide.isXiaomi("Xiaomi", "Xiaomi", ""));
        assertTrue(KeepAliveGuide.isXiaomi("Xiaomi", "Redmi", null));
        assertTrue(KeepAliveGuide.isXiaomi("Xiaomi", "POCO", ""));
        assertTrue(KeepAliveGuide.isXiaomi("Unknown", "Unknown", "V816"));
        assertTrue(KeepAliveGuide.isXiaomi("unknown", "unknown", "HyperOS"));
        assertFalse(KeepAliveGuide.isXiaomi("samsung", "samsung", ""));
        assertFalse(KeepAliveGuide.isXiaomi("Google", "Pixel", null));
        assertFalse(KeepAliveGuide.isXiaomi(null, null, "  "));
    }

    @Test public void guidePrioritizesAccessibilityThenBatteryThenNotification() {
        KeepAliveGuide.Snapshot s0 = snapshot(false, false, false, true, true, false);
        KeepAliveGuide.Summary m0 = KeepAliveGuide.summary(s0);
        assertEquals(0, m0.readyCount);
        assertEquals(KeepAliveGuide.Purpose.ACCESSIBILITY, m0.nextPurpose);
        assertEquals("去开启无障碍", KeepAliveGuide.nextButtonLabel(m0));

        KeepAliveGuide.Snapshot s1 = snapshot(true, false, false, true, true, false);
        KeepAliveGuide.Summary m1 = KeepAliveGuide.summary(s1);
        assertEquals(1, m1.readyCount);
        assertEquals(KeepAliveGuide.Purpose.BATTERY, m1.nextPurpose);
        assertEquals("还需设置：电池优化、通知权限。自启动需手动确认。",
                KeepAliveGuide.summaryDetail(m1, s1));

        KeepAliveGuide.Snapshot s2 = snapshot(true, true, false, false, true, false);
        KeepAliveGuide.Summary m2 = KeepAliveGuide.summary(s2);
        assertEquals(2, m2.readyCount);
        assertEquals(KeepAliveGuide.Purpose.NOTIFICATION, m2.nextPurpose);
        assertEquals("还需设置：通知权限。自启动需手动确认。",
                KeepAliveGuide.summaryDetail(m2, s2));
    }

    @Test public void guideDetailListsOnlyMissingItemsWhenNonSequential() {
        KeepAliveGuide.Snapshot s = snapshot(false, true, false, false, false, false);
        KeepAliveGuide.Summary m = KeepAliveGuide.summary(s);
        assertEquals("还需设置：无障碍、通知权限。自启动需手动确认。",
                KeepAliveGuide.summaryDetail(m, s));
    }

    @Test public void guideReadyStateHasNoNextAction() {
        KeepAliveGuide.Summary m = KeepAliveGuide.summary(snapshot(true, true, true, false, true, true));
        assertEquals(3, m.readyCount);
        assertNull(m.nextPurpose);
        assertEquals("核心权限已就绪", KeepAliveGuide.nextButtonLabel(m));
        assertTrue(KeepAliveGuide.nextChain(m).isEmpty());
        assertTrue(KeepAliveGuide.summaryDetail(m, snapshot(true, true, true, false, true, true))
                .contains("自启动仍需手动确认"));
    }

    @Test public void nextChainMatchesPurpose() {
        KeepAliveGuide.Summary a11y = KeepAliveGuide.summary(snapshot(false, true, true, false, false, false));
        assertEquals(KeepAliveGuide.accessibilityChain(), KeepAliveGuide.nextChain(a11y));
        KeepAliveGuide.Summary bat = KeepAliveGuide.summary(snapshot(true, false, true, false, false, false));
        assertEquals(KeepAliveGuide.batteryChain(), KeepAliveGuide.nextChain(bat));
        KeepAliveGuide.Summary notif = KeepAliveGuide.summary(snapshot(true, true, false, false, false, false));
        assertEquals(KeepAliveGuide.notificationSettingsChain(), KeepAliveGuide.nextChain(notif));
    }

    @Test public void accessibilityAndBatteryChainsAreOneTapWithSafeFallbacks() {
        List<KeepAliveGuide.Target> a11y = KeepAliveGuide.accessibilityChain();
        assertEquals(KeepAliveGuide.ACTION_ACCESSIBILITY, a11y.get(0).action);
        assertEquals(KeepAliveGuide.ACTION_APP_DETAILS, a11y.get(1).action);
        assertTrue(a11y.get(1).packageUri);
        assertEquals(KeepAliveGuide.ACTION_APP_SETTINGS, a11y.get(2).action);

        List<KeepAliveGuide.Target> battery = KeepAliveGuide.batteryChain();
        assertEquals(KeepAliveGuide.ACTION_IGNORE_BATTERY, battery.get(0).action);
        // ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS needs a manifest permission we do not declare.
        for (KeepAliveGuide.Target t : battery) {
            assertFalse("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS".equals(t.action));
        }
        assertTrue(battery.size() >= 2);
        assertNotNull(battery.get(battery.size() - 1).action);
    }

    @Test public void miuiBatterySaverAndAutostartChainsHaveFallbacks() {
        List<KeepAliveGuide.Target> saver = KeepAliveGuide.miuiBatterySaverChain();
        assertEquals(KeepAliveGuide.ACTION_MIUI_APP_BATTERY, saver.get(0).action);
        assertTrue(saver.get(0).packageUri);
        assertEquals(KeepAliveGuide.ACTION_IGNORE_BATTERY, saver.get(1).action);

        List<KeepAliveGuide.Target> auto = KeepAliveGuide.autostartChain(true);
        assertEquals(4, auto.size());
        for (int i = 0; i < 2; i++) {
            assertEquals(KeepAliveGuide.MIUI_SECURITY_PACKAGE, auto.get(i).packageName);
            assertEquals(KeepAliveGuide.MIUI_AUTOSTART_CLASS, auto.get(i).className);
        }
        assertEquals(KeepAliveGuide.ACTION_MAIN, auto.get(0).action);
        assertNull(auto.get(1).action);
        assertEquals(KeepAliveGuide.ACTION_APP_DETAILS, auto.get(2).action);

        List<KeepAliveGuide.Target> generic = KeepAliveGuide.autostartChain(false);
        assertEquals(KeepAliveGuide.ACTION_APP_DETAILS, generic.get(0).action);
        for (KeepAliveGuide.Target t : generic) {
            assertFalse(KeepAliveGuide.MIUI_SECURITY_PACKAGE.equals(t.packageName));
        }
    }

    @Test public void notificationChainsCarryExactExtrasAndActions() {
        List<KeepAliveGuide.Target> settings = KeepAliveGuide.notificationSettingsChain();
        assertEquals("android.settings.APP_NOTIFICATION_SETTINGS", settings.get(0).action);
        assertTrue(settings.get(0).appPackageExtra);
        assertFalse(settings.get(0).packageUri);

        List<KeepAliveGuide.Target> listener = KeepAliveGuide.notificationListenerChain();
        assertEquals("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS", listener.get(0).action);
        assertFalse(listener.get(0).appPackageExtra);
        assertTrue(listener.size() >= 2);
    }

    @Test public void notificationPermissionLogicRespectsSdkLevel() {
        assertFalse(KeepAliveGuide.shouldRequestNotificationPermission(32, false));
        assertTrue(KeepAliveGuide.shouldRequestNotificationPermission(33, false));
        assertFalse(KeepAliveGuide.shouldRequestNotificationPermission(34, true));
        assertTrue(KeepAliveGuide.notificationsAllowed(28, true, false));
        assertFalse(KeepAliveGuide.notificationsAllowed(33, true, false));
        assertTrue(KeepAliveGuide.notificationsAllowed(33, true, true));
        assertFalse(KeepAliveGuide.notificationsAllowed(33, false, true));
    }

    @Test public void keepAliveAndSyncLabelsMatchObservedStateWithoutOverclaiming() {
        assertEquals("运行中", KeepAliveGuide.keepAliveValue(true, true));
        assertEquals("待恢复", KeepAliveGuide.keepAliveValue(true, false));
        assertEquals("未开启", KeepAliveGuide.keepAliveValue(false, true));

        assertEquals("开启 · 1 小时", KeepAliveGuide.backgroundSyncValue(true));
        assertEquals("未开启", KeepAliveGuide.backgroundSyncValue(false));
        assertTrue(KeepAliveGuide.BACKGROUND_SYNC_SUB.contains("1 小时"));
        assertTrue(KeepAliveGuide.BACKGROUND_SYNC_SUB.contains("保活不触发数据同步"));
        assertTrue(KeepAliveGuide.BACKGROUND_SYNC_SUB.contains("可能被系统延后"));

        assertEquals("当前卡片已隐藏", KeepAliveGuide.recentsValue(true));
        assertEquals("显示卡片", KeepAliveGuide.recentsValue(false));
        assertTrue(KeepAliveGuide.RECENTS_SUB.contains("不保证阻止系统清理或强制停止"));
        assertEquals("需手动确认", KeepAliveGuide.AUTOSTART_UNKNOWN_VALUE);
    }

    private static KeepAliveGuide.Snapshot snapshot(boolean a11y, boolean battery, boolean notifications,
                                                     boolean listener, boolean wanted, boolean running) {
        return new KeepAliveGuide.Snapshot(a11y, battery, notifications, listener, wanted, running, true);
    }
}
