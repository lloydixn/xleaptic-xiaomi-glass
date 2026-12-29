package io.github.xleaptic;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java policy/model for the permission & keep-alive guide. No Android imports so local unit
 * tests cover readiness order, wording boundaries and settings-intent fallback chains without a device.
 */
final class KeepAliveGuide {
    static final String ACTION_MAIN = "android.intent.action.MAIN";
    static final String ACTION_ACCESSIBILITY = "android.settings.ACCESSIBILITY_SETTINGS";
    static final String ACTION_IGNORE_BATTERY = "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS";
    static final String ACTION_MIUI_APP_BATTERY = "miui.intent.action.APP_BATTERY_CONFIG";
    static final String ACTION_APP_DETAILS = "android.settings.APPLICATION_DETAILS_SETTINGS";
    static final String ACTION_APP_SETTINGS = "android.settings.APPLICATION_SETTINGS";
    static final String ACTION_APP_NOTIFICATION = "android.settings.APP_NOTIFICATION_SETTINGS";
    static final String ACTION_NOTIFICATION_LISTENER = "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS";

    static final String MIUI_SECURITY_PACKAGE = "com.miui.securitycenter";
    static final String MIUI_AUTOSTART_CLASS =
            "com.miui.permcenter.autostart.AutoStartManagementActivity";

    static final String AUTOSTART_UNKNOWN_VALUE = "需手动确认";
    static final String BACKGROUND_SYNC_SUB =
            "开启后由系统按约 1 小时周期排程，可能被系统延后；保活不触发数据同步";
    static final String RECENTS_SUB =
            "只隐藏最近任务卡片，不保证阻止系统清理或强制停止";

    private KeepAliveGuide() {}

    /** Description of one candidate settings Intent, converted to an Android Intent by the Activity. */
    static final class Target {
        final String action;          // nullable for explicit-component fallback
        final String packageName;     // optional target component package
        final String className;       // optional target component class
        final boolean packageUri;     // append package:<own package> data Uri
        final boolean appPackageExtra; // add Settings.EXTRA_APP_PACKAGE

        Target(String action, String packageName, String className,
               boolean packageUri, boolean appPackageExtra) {
            this.action = action;
            this.packageName = packageName;
            this.className = className;
            this.packageUri = packageUri;
            this.appPackageExtra = appPackageExtra;
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Target)) return false;
            Target other = (Target) o;
            return packageUri == other.packageUri && appPackageExtra == other.appPackageExtra
                    && eq(action, other.action) && eq(packageName, other.packageName)
                    && eq(className, other.className);
        }

        @Override public int hashCode() {
            int h = action == null ? 0 : action.hashCode();
            h = 31 * h + (packageName == null ? 0 : packageName.hashCode());
            h = 31 * h + (className == null ? 0 : className.hashCode());
            h = 31 * h + (packageUri ? 1 : 0);
            h = 31 * h + (appPackageExtra ? 3 : 0);
            return h;
        }

        @Override public String toString() {
            return "Target{" + action + " " + packageName + "/" + className + "}";
        }

        private static boolean eq(Object a, Object b) { return a == null ? b == null : a.equals(b); }
    }

    /** Point-in-time states that can be queried from public Android APIs (autostart is intentionally absent). */
    static final class Snapshot {
        final boolean accessibilityEnabled;
        final boolean batteryIgnored;
        final boolean notificationsAllowed;
        final boolean notificationListenerGranted;
        final boolean keepAliveWanted;
        final boolean keepAliveRunning;
        final boolean backgroundSyncEnabled;

        Snapshot(boolean accessibilityEnabled, boolean batteryIgnored, boolean notificationsAllowed,
                 boolean notificationListenerGranted, boolean keepAliveWanted,
                 boolean keepAliveRunning, boolean backgroundSyncEnabled) {
            this.accessibilityEnabled = accessibilityEnabled;
            this.batteryIgnored = batteryIgnored;
            this.notificationsAllowed = notificationsAllowed;
            this.notificationListenerGranted = notificationListenerGranted;
            this.keepAliveWanted = keepAliveWanted;
            this.keepAliveRunning = keepAliveRunning;
            this.backgroundSyncEnabled = backgroundSyncEnabled;
        }
    }

    enum Purpose { ACCESSIBILITY, BATTERY, NOTIFICATION }

    static final class Summary {
        final int readyCount;
        final int totalCount = 3;
        final Purpose nextPurpose; // null when all detectable core permissions are ready

        Summary(int readyCount, Purpose nextPurpose) {
            this.readyCount = readyCount;
            this.nextPurpose = nextPurpose;
        }
    }

    static boolean isXiaomi(String manufacturer, String brand, String miuiVersion) {
        if (!isBlank(miuiVersion)) return true;
        String m = lower(manufacturer);
        String b = lower(brand);
        return isVendorName(m) || isVendorName(b);
    }

    private static boolean isVendorName(String value) {
        return value.contains("xiaomi") || value.contains("redmi") || value.contains("poco");
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static boolean isBlank(String value) { return value == null || value.trim().isEmpty(); }

    static Summary summary(Snapshot snapshot) {
        int ready = 0;
        Purpose next = null;
        if (snapshot.accessibilityEnabled) ready++; else if (next == null) next = Purpose.ACCESSIBILITY;
        if (snapshot.batteryIgnored) ready++; else if (next == null) next = Purpose.BATTERY;
        if (snapshot.notificationsAllowed) ready++; else if (next == null) next = Purpose.NOTIFICATION;
        return new Summary(ready, next);
    }

    static String summaryTitle(Summary summary) {
        return summary.nextPurpose == null
                ? "核心权限已就绪 3/3"
                : "纯手机保活 · 核心权限 " + summary.readyCount + "/" + summary.totalCount;
    }

    static String summaryDetail(Summary summary, Snapshot snapshot) {
        if (summary.nextPurpose == null) return "无障碍、电池优化与通知权限均已开启；自启动仍需手动确认。";
        List<String> missing = new ArrayList<>();
        if (!snapshot.accessibilityEnabled) missing.add("无障碍");
        if (!snapshot.batteryIgnored) missing.add("电池优化");
        if (!snapshot.notificationsAllowed) missing.add("通知权限");
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < missing.size(); i++) {
            if (i > 0) joined.append("、");
            joined.append(missing.get(i));
        }
        return "还需设置：" + joined + "。自启动需手动确认。";
    }

    static String nextButtonLabel(Summary summary) {
        if (summary.nextPurpose == null) return "核心权限已就绪";
        switch (summary.nextPurpose) {
            case ACCESSIBILITY: return "去开启无障碍";
            case BATTERY: return "去设置电池优化";
            default: return "去开启通知权限";
        }
    }

    static List<Target> nextChain(Summary summary) {
        if (summary.nextPurpose == null) return Collections.emptyList();
        switch (summary.nextPurpose) {
            case ACCESSIBILITY: return accessibilityChain();
            case BATTERY: return batteryChain();
            default: return notificationSettingsChain();
        }
    }

    static List<Target> accessibilityChain() {
        return chain(action(ACTION_ACCESSIBILITY, false, false), appDetails(), appSettings());
    }

    /**
     * Uses the public battery-optimization list (no manifest permission needed). Intentionally does NOT
     * use ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, which requires REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
     * in AndroidManifest and a user confirmation dialog.
     */
    static List<Target> batteryChain() {
        return chain(action(ACTION_IGNORE_BATTERY, false, false), appDetails(), appSettings());
    }

    /** Supplementary MIUI/HyperOS power-saving policy page (省电策略 → 无限制). */
    static List<Target> miuiBatterySaverChain() {
        return chain(action(ACTION_MIUI_APP_BATTERY, true, false),
                action(ACTION_IGNORE_BATTERY, false, false), appDetails(), appSettings());
    }

    static List<Target> autostartChain(boolean xiaomi) {
        if (!xiaomi) return appDetailsChain();
        return chain(
                component(ACTION_MAIN, MIUI_SECURITY_PACKAGE, MIUI_AUTOSTART_CLASS),
                component(null, MIUI_SECURITY_PACKAGE, MIUI_AUTOSTART_CLASS),
                appDetails(), appSettings());
    }

    static List<Target> notificationSettingsChain() {
        return chain(action(ACTION_APP_NOTIFICATION, false, true), appDetails(), appSettings());
    }

    static List<Target> notificationListenerChain() {
        return chain(action(ACTION_NOTIFICATION_LISTENER, false, false), appDetails(), appSettings());
    }

    static List<Target> appDetailsChain() {
        return chain(appDetails(), appSettings());
    }

    private static Target action(String action, boolean packageUri, boolean extraAppPackage) {
        return new Target(action, null, null, packageUri, extraAppPackage);
    }

    private static Target component(String action, String pkg, String cls) {
        return new Target(action, pkg, cls, false, false);
    }

    private static Target appDetails() { return action(ACTION_APP_DETAILS, true, false); }
    private static Target appSettings() { return action(ACTION_APP_SETTINGS, false, false); }

    private static List<Target> chain(Target... targets) {
        return Collections.unmodifiableList(new ArrayList<>(Arrays.asList(targets)));
    }

    static boolean shouldRequestNotificationPermission(int sdkInt, boolean runtimeGranted) {
        return sdkInt >= 33 && !runtimeGranted;
    }

    static boolean notificationsAllowed(int sdkInt, boolean managerEnabled, boolean runtimeGranted) {
        return sdkInt < 33 ? managerEnabled : managerEnabled && runtimeGranted;
    }

    static String keepAliveValue(boolean wanted, boolean running) {
        if (!wanted) return "未开启";
        return running ? "运行中" : "待恢复";
    }

    static String backgroundSyncValue(boolean enabled) {
        return enabled ? "开启 · 1 小时" : "未开启";
    }

    static String recentsValue(boolean hidden) {
        return hidden ? "当前卡片已隐藏" : "显示卡片";
    }
}
