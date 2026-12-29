package io.github.xleaptic;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * 通知监听服务：保留媒体会话读取能力；T36 起把系统通知交给消息提醒协调器推送到戒指。
 * 需要用户在系统「通知使用权」中授权。
 */
public final class MediaListenerService extends NotificationListenerService {
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        MessageReminderCoordinator.get(this).onNotificationPosted(sbn);
    }
}
