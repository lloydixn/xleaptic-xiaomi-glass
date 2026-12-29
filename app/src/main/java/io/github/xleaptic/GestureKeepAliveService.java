package io.github.xleaptic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 轻量前台服务：仅在手势跨应用控制开启且戒指连接/重连期间运行，
 * 防止 HyperOS 在息屏后冻结进程、丢掉 BLE 通知或延迟单击归组定时器。
 * 只保连接/手势与系统排程；后台数据同步仍由 SyncJobs 在后台同步设置开启时按约 1 小时周期调度，
 * 本服务从不主动发起数据同步。
 */
public final class GestureKeepAliveService extends Service {
    static final String CHANNEL = "gesture_keepalive";
    static final String HEARTBEAT_FILE = "guard_heartbeat";
    static final String ACTION_GUARD_RESTART = "io.github.xleaptic.action.GUARD_RESTART";
    private static final int NOTIFICATION_ID = 412;
    private static final long HEARTBEAT_INTERVAL_MS = 60_000L;
    private static final long HEARTBEAT_STALE_MS = 120_000L;
    /**
     * 防假死：沿用已有 60s 心跳，每 15 次心跳复核一次通知文案（15 分钟）。
     * 不新增定时器或唤醒；文案未变时 postStatus 不 notify。
     * 覆盖跨日格式切换，以及电量/同步更新回调漏掉的情况。
     */
    private static final int STATUS_REFRESH_EVERY_HEARTBEATS = 15;
    private int heartbeatCount;
    /** T21：本进程内前台服务是否已存活（去重 sync() 重复 startForegroundService）。 */
    private static volatile boolean alive;
    private static GestureKeepAliveService instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable heartbeatTask = this::writeHeartbeat;
    private final Runnable statusTask = this::postStatus;
    /** 最近一次已发布通知的副标题文案；仅在变化时 notify（不轮询）。 */
    private String lastStatusText = "";
    private boolean receiverRegistered;
    private final BroadcastReceiver wakeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (action == null) return;
            RingSession session = RingSession.get(GestureKeepAliveService.this);
            if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)) {
                session.setScreenInteractive(true);
                session.kickReconnect(action);
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                session.setScreenInteractive(false);
            } else if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
                session.kickReconnect(action);
            } else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                    && intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_ON) {
                session.kickReconnect(action);
            }
        }
    };

    /** 权限与保活页的手动守护开关；默认开启，兼容既有自动守护行为。 */
    static boolean guardEnabled(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(KeepAliveSettings.PREFS, Context.MODE_PRIVATE);
        Boolean stored = prefs.contains(KeepAliveSettings.KEY_GUARD_ENABLED)
                ? prefs.getBoolean(KeepAliveSettings.KEY_GUARD_ENABLED, KeepAliveSettings.DEFAULT_GUARD_ENABLED)
                : null;
        return KeepAliveSettings.guardEnabled(stored);
    }

    static void setGuardEnabled(Context context, boolean enabled) {
        context.getApplicationContext()
                .getSharedPreferences(KeepAliveSettings.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KeepAliveSettings.KEY_GUARD_ENABLED, enabled).apply();
    }

    static void sync(Context context) {
        Context app = context.getApplicationContext();
        // 手动开关关闭时不启动守护并停止现有服务/看门狗；开启时配置仍开启则即使无障碍短暂掉线也保留守护，
        // 由系统设置重新开启后自动接管；关闭自定义手势或手动断开戒指后 wanted=false，前台守护与看门狗都会停止。
        boolean keep = KeepAliveSettings.shouldRun(guardEnabled(app),
                RingSession.get(app).shouldKeepGestureAlive(), wanted(app));
        Intent intent = new Intent(app, GestureKeepAliveService.class);
        try {
            if (keep) {
                // T21 去重：服务已存活（静态 alive 且心跳新鲜）时不再重复 startForegroundService，
                // 避免每次状态变化都拉起 onStartCommand → 重建通知/写心跳/排程检查；
                // 若静态 alive 假死（服务被杀/心跳缺失或过期）则照常拉起，另外 15 分钟看门狗低频巡检兜底。
                if (!isAlive(app)) app.startForegroundService(intent);
                GestureWatchdog.schedule(app);
            } else {
                alive = false;
                app.stopService(intent);
                GestureWatchdog.cancel(app);
            }
        } catch (RuntimeException e) {
            Log.w("Xleaptic", "gesture keepalive service update failed", e);
        }
    }

    /** T21：服务是否真实存活——内存标志 + 实例 + 心跳文件新鲜度（防静态 alive 假死）。 */
    static boolean isAlive(Context context) {
        return alive && instance != null && heartbeatFresh(context);
    }

    /**
     * T21：常驻通知数据变化时调用（电量变化、同步保存完成）。只在服务存活时更新；
     * 连续调用在该服务的 main 线程合并为一次，文案未变不重复 notify，不新增任何定时/轮询。
     */
    static void refreshStatus(Context context) {
        GestureKeepAliveService service = instance;
        if (service == null || !alive) return;
        service.main.removeCallbacks(service.statusTask);
        service.main.post(service.statusTask);
    }

    private void postStatus() {
        if (!alive || instance != this) return;
        String text = statusText();
        if (text.equals(lastStatusText)) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        lastStatusText = text;
        try {
            nm.notify(NOTIFICATION_ID, buildNotification(text));
        } catch (RuntimeException e) {
            Log.w("Xleaptic", "gesture keepalive notification update failed", e);
        }
    }

    private String statusText() {
        RingSession session = RingSession.get(this);
        return GuardNotificationText.summary(session.batteryForNotification(), session.lastSyncAt(),
                System.currentTimeMillis(), java.time.ZoneId.systemDefault());
    }

    /** 仅依据持久化配置判断是否应保活；用于主进程被重建时恢复前台服务。 */
    static boolean wanted(Context context) {
        Context app = context.getApplicationContext();
        // 夜间省电窗口内挂起保活，避免看门狗/重连在窗口内把长连拉回。
        if (NightPowerSaving.active(app)) return false;
        boolean guardOn = guardEnabled(app);
        String address = app.getSharedPreferences("device", Context.MODE_PRIVATE).getString("address", "");
        boolean hasRing = !address.isEmpty();
        boolean paused = hasRing && RingHandoff.isPaused(app, address);
        boolean gesturesEnabled = hasRing && !paused
                && GestureActions.enabled(GestureActions.preferences(app), address);
        return KeepAliveSettings.wanted(guardOn, hasRing, paused, gesturesEnabled);
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL, "戒指手势连接",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("保持戒指手势蓝牙连接和后台识别");
                channel.setShowBadge(false);
                channel.enableVibration(false);
                channel.setSound(null, null);
                nm.createNotificationChannel(channel);
            }
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(wakeReceiver, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(wakeReceiver, filter);
        receiverRegistered = true;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        boolean keep = KeepAliveSettings.shouldRun(guardEnabled(this),
                RingSession.get(this).shouldKeepGestureAlive(), wanted(this));
        if (!keep) {
            alive = false;
            GestureWatchdog.cancel(this);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        String text = statusText();
        Notification notification = buildNotification(text);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            alive = true;
            lastStatusText = text;
        } catch (RuntimeException e) {
            // Android 12+ 后台启动限制或厂商拒绝时安全退出，避免未捕获异常导致进程崩溃循环。
            Log.w("Xleaptic", "startForeground denied; stopping keepalive service", e);
            alive = false;
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        AccessibilitySelfHeal.restoreIfNeeded(this);
        writeHeartbeat();
        // 单进程保活：用 JobScheduler 低频巡检替代独立 :guard 进程，减少内存/CPU 开销。
        GestureWatchdog.schedule(this);
        return START_STICKY;
    }

    static boolean heartbeatFresh(Context context) {
        File file = new File(context.getFilesDir(), HEARTBEAT_FILE);
        if (!file.exists()) return false;
        long age = System.currentTimeMillis() - file.lastModified();
        return age >= 0 && age <= HEARTBEAT_STALE_MS;
    }

    private void writeHeartbeat() {
        File file = new File(getFilesDir(), HEARTBEAT_FILE);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(String.valueOf(System.currentTimeMillis()).getBytes(StandardCharsets.US_ASCII));
        } catch (RuntimeException | java.io.IOException e) {
            Log.w("Xleaptic", "write keepalive heartbeat failed", e);
        }
        heartbeatCount++;
        if (heartbeatCount % STATUS_REFRESH_EVERY_HEARTBEATS == 0) postStatus();
        main.removeCallbacks(heartbeatTask);
        main.postDelayed(heartbeatTask, HEARTBEAT_INTERVAL_MS);
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        // 用户从最近任务划掉卡片时，前台服务和戒指连接仍继续；若此时恰好掉线，立即重连。
        Log.i("Xleaptic", "task removed; keepalive service continues");
        super.onTaskRemoved(rootIntent);
        RingSession.get(this).kickReconnect("task removed");
    }

    @Override public void onDestroy() {
        main.removeCallbacks(heartbeatTask);
        main.removeCallbacks(statusTask);
        alive = false;
        if (instance == this) instance = null;
        // 主动销毁立即清除心跳文件，避免权限与保活页在最长 2 分钟陈旧窗口内误报「运行中」。
        try { new File(getFilesDir(), HEARTBEAT_FILE).delete(); }
        catch (RuntimeException e) { Log.w("Xleaptic", "clear keepalive heartbeat failed", e); }
        if (receiverRegistered) {
            try {
                unregisterReceiver(wakeReceiver);
            } catch (RuntimeException ignored) {}
            receiverRegistered = false;
        }
        super.onDestroy();
    }

    private Notification buildNotification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_ring)
                .setContentTitle("戒指手势服务")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}