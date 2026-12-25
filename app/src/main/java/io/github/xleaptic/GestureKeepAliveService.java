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
 */
public final class GestureKeepAliveService extends Service {
    static final String CHANNEL = "gesture_keepalive";
    static final String HEARTBEAT_FILE = "guard_heartbeat";
    static final String ACTION_GUARD_RESTART = "io.github.xleaptic.action.GUARD_RESTART";
    private static final int NOTIFICATION_ID = 412;
    private static final long HEARTBEAT_INTERVAL_MS = 60_000L;
    private static final long HEARTBEAT_STALE_MS = 120_000L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable heartbeatTask = this::writeHeartbeat;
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

    static void sync(Context context) {
        Context app = context.getApplicationContext();
        // 配置仍开启时即使无障碍短暂掉线也保留守护，让 :guard 进程有机会恢复/提示；
        // 关闭自定义手势或手动断开戒指后 wanted=false，两个服务都会停止。
        boolean keep = RingSession.get(app).shouldKeepGestureAlive() || wanted(app);
        Intent intent = new Intent(app, GestureKeepAliveService.class);
        try {
            if (keep) {
                app.startForegroundService(intent);
                GestureWatchdog.schedule(app);
            } else {
                app.stopService(intent);
                GestureWatchdog.cancel(app);
            }
        } catch (RuntimeException e) {
            Log.w("Xleaptic", "gesture keepalive service update failed", e);
        }
    }

    /** 仅依据持久化配置判断是否应保活；用于主进程被重建时恢复前台服务。 */
    static boolean wanted(Context context) {
        Context app = context.getApplicationContext();
        String address = app.getSharedPreferences("device", Context.MODE_PRIVATE).getString("address", "");
        return !address.isEmpty()
                && !RingHandoff.isPaused(app, address)
                && GestureActions.enabled(GestureActions.preferences(app), address);
    }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL, "xLeaptic 手势连接",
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
        boolean keep = RingSession.get(this).shouldKeepGestureAlive();
        if (!keep && !wanted(this)) {
            GestureWatchdog.cancel(this);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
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
        if (receiverRegistered) {
            try {
                unregisterReceiver(wakeReceiver);
            } catch (RuntimeException ignored) {}
            receiverRegistered = false;
        }
        super.onDestroy();
    }

    private Notification buildNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_ring)
                .setContentTitle("xLeaptic 手势服务")
                .setContentText("保持戒指手势蓝牙连接")
                .setContentIntent(open)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}