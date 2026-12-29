package io.github.xleaptic;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * Posts one notification when a ring newly reports charging and battery percent 100.
 * Evidence: opcode 3 BatteryRsp payload[0]=percent, payload[1]==1 charging.
 * Separate from the gesture keepalive notification.
 */
final class ChargeFullNotifier {
    static final String CHANNEL = "ring_charge_full";
    static final int NOTIFICATION_ID = 0x4346;
    private static final String PREFS = "device_info";

    private ChargeFullNotifier() {}

    /** True when this sample is the transition into charging at 100%. */
    static boolean newlyFull(boolean wasFull, int percent, boolean charging) {
        return charging && percent == 100 && !wasFull;
    }

    static boolean isFull(int percent, boolean charging) {
        return charging && percent == 100;
    }

    static void onBattery(Context context, String mac, int percent, boolean charging) {
        if (context == null || mac == null || mac.isEmpty()) return;
        if (percent < 0 || percent > 100) return;
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = "charge_full." + mac;
        boolean wasFull = prefs.getBoolean(key, false);
        boolean full = isFull(percent, charging);
        if (newlyFull(wasFull, percent, charging)) {
            show(context.getApplicationContext());
        }
        if (wasFull != full) {
            prefs.edit().putBoolean(key, full).apply();
        }
    }

    private static void show(Context app) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "戒指充电完成", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("戒指充电达到 100% 时提醒");
            channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            channel.enableVibration(true);
            nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(app, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(app, NOTIFICATION_ID, open, flags);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(app, CHANNEL)
                : new Notification.Builder(app);
        builder.setSmallIcon(R.drawable.ic_ring)
                .setContentTitle("戒指已充满")
                .setContentText("充电已达到 100%")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_STATUS)
                .setPriority(Notification.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL);
        nm.notify(NOTIFICATION_ID, builder.build());
    }
}
