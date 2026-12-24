package io.github.xleaptic;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityManager;

import java.io.File;
import java.util.List;

/**
 * 独立 :guard 进程中的轻量守护前台服务（完全不涉及 root）。
 *
 * 只做两件事：
 * 1. 每 20 秒检查一次手势前台服务写出的心跳文件；若主进程/FGS 掉线超过 50 秒，
 *    拉起 GestureKeepAliveService（跨进程 startForegroundService）。
 * 2. 检查无障碍服务是否仍被系统启用；如果被关闭且用户通过 ADB 授予了
 *    WRITE_SECURE_SETTINGS，则自动写回无障碍设置触发系统重新绑定；
 *    未授权时只能更新通知，提示用户手动重新开启。
 *
 * 常态开销：一个文件 mtime 检查 + 一次 AccessibilityManager 查询 / 20 秒，
 * 无轮询广播、无 WakeLock、无常驻子进程。
 */
public final class GestureGuardService extends Service {
    private static final String TAG = "Xleaptic";
    private static final String CHANNEL = "gesture_guard";
    private static final int NOTIFICATION_ID = 413;
    private static final long CHECK_INTERVAL_MS = 20_000L;
    private static final long HEARTBEAT_STALE_MS = 50_000L;
    private static final long RESTORE_THROTTLE_MS = 15_000L;
    private static final String ACCESSIBILITY_COMPONENT =
            "io.github.xleaptic/io.github.xleaptic.RingControlService";
    private static final String ACTION_STOP = "io.github.xleaptic.action.STOP_GESTURE_GUARD";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable checkTask = this::checkAndHeal;
    private long lastRestartAt;
    private long lastRestoreAt;
    private Boolean lastShownAccessibility;

    static void start(Context context) {
        Context app = context.getApplicationContext();
        try {
            app.startForegroundService(new Intent(app, GestureGuardService.class));
        } catch (RuntimeException e) {
            Log.w(TAG, "guard service start failed", e);
        }
    }

    static void stop(Context context) {
        Context app = context.getApplicationContext();
        try {
            app.stopService(new Intent(app, GestureGuardService.class));
        } catch (RuntimeException e) {
            Log.w(TAG, "guard service stop failed", e);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL, "xLeaptic 后台守护",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("独立守护进程：保持戒指手势前台服务与无障碍服务存活");
                channel.setShowBadge(false);
                channel.enableVibration(false);
                channel.setSound(null, null);
                nm.createNotificationChannel(channel);
            }
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean accessibilityEnabled = isAccessibilityEnabled();
        startForegroundCompat(buildNotification(accessibilityEnabled));
        lastShownAccessibility = accessibilityEnabled;
        main.removeCallbacks(checkTask);
        main.postDelayed(checkTask, CHECK_INTERVAL_MS);
        return START_STICKY;
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void checkAndHeal() {
        boolean accessibilityEnabled = isAccessibilityEnabled();

        if (!accessibilityEnabled && hasWriteSecureSettings()
                && SystemClock.elapsedRealtime() - lastRestoreAt >= RESTORE_THROTTLE_MS) {
            lastRestoreAt = SystemClock.elapsedRealtime();
            if (restoreAccessibilitySetting()) {
                Log.i(TAG, "guard restored accessibility service via secure settings");
                accessibilityEnabled = isAccessibilityEnabled();
            }
        }

        if (!heartbeatFresh()) {
            restartMainService();
        }

        if (lastShownAccessibility == null || lastShownAccessibility != accessibilityEnabled) {
            lastShownAccessibility = accessibilityEnabled;
            updateNotification(accessibilityEnabled);
        }
        main.postDelayed(checkTask, CHECK_INTERVAL_MS);
    }

    private boolean heartbeatFresh() {
        File file = new File(getFilesDir(), GestureKeepAliveService.HEARTBEAT_FILE);
        if (!file.exists()) return false;
        long age = System.currentTimeMillis() - file.lastModified();
        return age >= 0 && age <= HEARTBEAT_STALE_MS;
    }

    private void restartMainService() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastRestartAt < RESTORE_THROTTLE_MS) return;
        lastRestartAt = now;
        try {
            Intent intent = new Intent(this, GestureKeepAliveService.class)
                    .setAction(GestureKeepAliveService.ACTION_GUARD_RESTART);
            startForegroundService(intent);
            Log.i(TAG, "guard restarted main gesture keepalive service");
        } catch (RuntimeException e) {
            Log.w(TAG, "guard failed to restart main gesture service", e);
        }
    }

    private boolean isAccessibilityEnabled() {
        AccessibilityManager manager = getSystemService(AccessibilityManager.class);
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

    private boolean hasWriteSecureSettings() {
        return checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean restoreAccessibilitySetting() {
        try {
            String current = Settings.Secure.getString(getContentResolver(), "enabled_accessibility_services");
            if (current == null || "null".equals(current)) current = "";
            boolean present = false;
            for (String item : current.split(":")) {
                if (ACCESSIBILITY_COMPONENT.equalsIgnoreCase(item.trim())) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                String next = current.isEmpty() ? ACCESSIBILITY_COMPONENT
                        : current + ":" + ACCESSIBILITY_COMPONENT;
                Settings.Secure.putString(getContentResolver(), "enabled_accessibility_services", next);
            }
            Settings.Secure.putInt(getContentResolver(), "accessibility_enabled", 1);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "restore accessibility setting failed", e);
            return false;
        }
    }

    private void updateNotification(boolean accessibilityEnabled) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification(accessibilityEnabled));
        } catch (RuntimeException e) {
            Log.w(TAG, "guard notification update failed", e);
        }
    }

    private Notification buildNotification(boolean accessibilityEnabled) {
        Intent open = accessibilityEnabled
                ? new Intent(this, MainActivity.class)
                : new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pending = PendingIntent.getActivity(this, accessibilityEnabled ? 0 : 1, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_ring)
                .setContentTitle("xLeaptic 后台守护")
                .setContentText(accessibilityEnabled
                        ? "独立进程守护中 · 保持手势服务存活"
                        : "无障碍服务未开启，点此重新开启")
                .setContentIntent(pending)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    @Override public void onDestroy() {
        main.removeCallbacks(checkTask);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}