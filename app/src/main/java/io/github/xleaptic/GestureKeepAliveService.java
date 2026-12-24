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
    private static final int NOTIFICATION_ID = 412;
    private static final long HEARTBEAT_INTERVAL_MS = 20_000L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable heartbeatTask = this::writeHeartbeat;
    private boolean receiverRegistered;
    private final BroadcastReceiver wakeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (action == null) return;
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                    && intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) != BluetoothAdapter.STATE_ON) {
                return;
            }
            RingSession.get(GestureKeepAliveService.this).kickReconnect(action);
        }
    };

    static void sync(Context context) {
        Context app = context.getApplicationContext();
        boolean keep = RingSession.get(app).shouldKeepGestureAlive();
        Intent intent = new Intent(app, GestureKeepAliveService.class);
        try {
            if (keep) {
                app.startForegroundService(intent);
            } else {
                app.stopService(intent);
            }
        } catch (RuntimeException e) {
            Log.w("Xleaptic", "gesture keepalive service update failed", e);
        }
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
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(wakeReceiver, filter, RECEIVER_NOT_EXPORTED);
        else registerReceiver(wakeReceiver, filter);
        receiverRegistered = true;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!RingSession.get(this).shouldKeepGestureAlive()) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        writeHeartbeat();
        main.removeCallbacks(heartbeatTask);
        main.postDelayed(heartbeatTask, HEARTBEAT_INTERVAL_MS);
        return START_STICKY;
    }

    private void writeHeartbeat() {
        File file = new File(getFilesDir(), HEARTBEAT_FILE);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(String.valueOf(System.currentTimeMillis()).getBytes(StandardCharsets.US_ASCII));
        } catch (RuntimeException | java.io.IOException e) {
            Log.w("Xleaptic", "write keepalive heartbeat failed", e);
        }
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