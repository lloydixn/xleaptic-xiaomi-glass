package io.github.xleaptic;

/**
 * 手势前台守护的手动开关与启停门控规则（纯逻辑，便于单测）。
 * 开关默认开启以保留既有自动守护行为；关闭后 app 打开、READY 重连、无障碍绑定与看门狗都不得再拉起守护。
 */
final class KeepAliveSettings {
    static final String PREFS = "app_settings";
    static final String KEY_GUARD_ENABLED = "guard_enabled";
    static final boolean DEFAULT_GUARD_ENABLED = true;

    private KeepAliveSettings() {}

    static boolean guardEnabled(Boolean stored) {
        return stored == null || stored;
    }

    static boolean wanted(boolean guardEnabled, boolean hasRing, boolean paused, boolean gesturesEnabled) {
        return guardEnabled && hasRing && !paused && gesturesEnabled;
    }

    static boolean shouldRun(boolean guardEnabled, boolean sessionKeepsAlive, boolean wanted) {
        return guardEnabled && (sessionKeepsAlive || wanted);
    }
}