package io.github.xleaptic;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityManager;

import java.util.List;

/** 单进程内的无障碍自愈：仅在已通过 ADB 授予 WRITE_SECURE_SETTINGS 且无障碍被关闭时写回设置。 */
final class AccessibilitySelfHeal {
    private static final String TAG = "Xleaptic";
    private static final String PREFS = "app_settings";
    private static final String KEY_USER_ENABLED = "accessibility_self_heal";
    private static final String COMPONENT =
            "io.github.xleaptic/io.github.xleaptic.RingControlService";

    private AccessibilitySelfHeal() {}

    /** 用户是否在「其他设置」中主动开启了无障碍自愈（默认关闭）。 */
    static boolean isUserEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_USER_ENABLED, false);
    }

    static void setUserEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_USER_ENABLED, enabled).apply();
    }

    static boolean isAccessibilityEnabled(Context context) {
        AccessibilityManager manager = context.getSystemService(AccessibilityManager.class);
        if (manager == null) return false;
        List<AccessibilityServiceInfo> services =
                manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        if (services == null) return false;
        for (AccessibilityServiceInfo info : services) {
            ResolveInfo resolve = info == null ? null : info.getResolveInfo();
            if (resolve == null || resolve.serviceInfo == null) continue;
            ServiceInfo service = resolve.serviceInfo;
            if ("io.github.xleaptic".equals(service.packageName)
                    && service.name != null && service.name.endsWith("RingControlService")) {
                return true;
            }
        }
        return false;
    }

    static boolean hasWriteSecureSettings(Context context) {
        return context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean restoreIfNeeded(Context context) {
        if (!isUserEnabled(context)) return false;
        if (isAccessibilityEnabled(context) || !hasWriteSecureSettings(context)) return false;
        try {
            String current = Settings.Secure.getString(context.getContentResolver(), "enabled_accessibility_services");
            if (current == null || "null".equals(current)) current = "";
            boolean present = false;
            for (String item : current.split(":")) {
                if (COMPONENT.equalsIgnoreCase(item.trim())) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                String next = current.isEmpty() ? COMPONENT : current + ":" + COMPONENT;
                Settings.Secure.putString(context.getContentResolver(), "enabled_accessibility_services", next);
            }
            Settings.Secure.putInt(context.getContentResolver(), "accessibility_enabled", 1);
            Log.i(TAG, "accessibility self-heal wrote enabled services");
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "accessibility self-heal failed", e);
            return false;
        }
    }
}