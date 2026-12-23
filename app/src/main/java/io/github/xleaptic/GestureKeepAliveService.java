package io.github.xleaptic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/**
 * 轻量前台服务：仅在手势跨应用控制开启且戒指连接/重连期间运行，
 * 防止 HyperOS 在息屏后冻结进程、丢掉 BLE 通知或延迟单击归组定时器。
 */
public final class GestureKeepAliveService extends Service {
    static final String CHANNEL = "gesture_keepalive";
    private static final int NOTIFICATION_ID = 412;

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
        return START_STICKY;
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