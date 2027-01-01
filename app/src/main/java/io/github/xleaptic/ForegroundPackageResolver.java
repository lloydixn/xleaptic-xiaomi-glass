package io.github.xleaptic;

import java.util.List;
import java.util.function.Supplier;

/**
 * 纯 Java 前台包名策略（不引用 Android 框架，供 RingControlService 调用并可单测）。
 * - resolve：处理「主动查询返回 null 时能否回退旧缓存」；
 * - pickWindow：按窗口焦点/活跃状态、活跃窗口根包名与纯回退顺序选择前台包名，避免把背后的桌面窗口误判成前台。
 */
final class ForegroundPackageResolver {
    private ForegroundPackageResolver() {}

    static String resolve(String cached, long cachedAt, long now, String fresh, long maxFallbackMs) {
        if (fresh != null && !fresh.isEmpty()) return fresh;
        if (cached != null && !cached.isEmpty() && now >= cachedAt && now - cachedAt <= maxFallbackMs) return cached;
        return null;
    }

    /** 单个无障碍窗口的轻量快照。pkg 为 null 表示该窗口根节点暂不可读或属于悬浮窗包名被过滤。 */
    static final class WindowCandidate {
        final boolean application, focused, active;
        final String pkg;

        WindowCandidate(boolean application, boolean focused, boolean active, String pkg) {
            this.application = application;
            this.focused = focused;
            this.active = active;
            this.pkg = pkg;
        }
    }

    /**
     * 前台窗口包名选择优先级：
     *   1. 焦点应用窗口（isFocused）且可读到非悬浮窗包名；
     *   2. 活跃应用窗口（isActive）且可读到非悬浮窗包名；
     *   3. getRootInActiveWindow() 的包名（懒加载调用，仅在 1、2 均未命中时查询）；
     *   4. 仅当列表中不存在任何焦点或活跃的应用窗口（部分平板/厂商窗口标志缺失场景）才回退第一个可读应用窗口包名；
     *   5. 存在焦点或活跃应用窗口但包名暂不可读时返回 null（交由上层有限时间缓存回退或按未知处理，绝不返回背后的桌面窗口）。
     */
    static String pickWindow(List<WindowCandidate> windows, Supplier<String> activeRootLookup) {
        boolean hasFocusedApp = false, hasActiveApp = false;
        if (windows != null) {
            for (WindowCandidate w : windows) {
                if (w == null || !w.application) continue;
                if (w.focused) hasFocusedApp = true;
                if (w.active) hasActiveApp = true;
            }
            for (WindowCandidate w : windows) {
                if (w != null && w.application && w.focused && isUsable(w.pkg)) return w.pkg;
            }
            for (WindowCandidate w : windows) {
                if (w != null && w.application && w.active && isUsable(w.pkg)) return w.pkg;
            }
        }
        String activeRoot = safeGet(activeRootLookup);
        if (isUsable(activeRoot)) return activeRoot;
        if (!hasFocusedApp && !hasActiveApp && windows != null) {
            for (WindowCandidate w : windows) {
                if (w != null && w.application && isUsable(w.pkg)) return w.pkg;
            }
        }
        return null;
    }

    private static boolean isUsable(String pkg) {
        return pkg != null && !pkg.isEmpty();
    }

    private static String safeGet(Supplier<String> lookup) {
        if (lookup == null) return null;
        try {
            String value = lookup.get();
            return isUsable(value) ? value : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}
