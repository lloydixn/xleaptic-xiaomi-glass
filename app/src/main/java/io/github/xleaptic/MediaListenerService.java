package io.github.xleaptic;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * 通知监听服务：保留媒体会话读取能力；T36 起把系统通知交给消息提醒协调器推送到戒指。
 * T48：同时重写带 RankingMap 的重载以便 OEM 版按 importance 过滤静默通知；两个重载各自直接分发，
 * 不调用 super，不相互调用，保证系统走任意入口都只处理一次。
 */
public final class MediaListenerService extends NotificationListenerService {
    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        MessageReminderCoordinator.get(this).onNotificationPosted(sbn, getCurrentRanking());
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn, RankingMap rankingMap) {
        MessageReminderCoordinator.get(this).onNotificationPosted(sbn, rankingMap);
    }
}
