package io.github.xleaptic;

import android.service.notification.NotificationListenerService;

/**
 * 空壳通知监听服务：不读取通知内容，只用于让 MediaSessionManager.getActiveSessions()
 * 能读取当前媒体会话的播放状态和包名。需要用户在系统「通知使用权」中授权。
 */
public final class MediaListenerService extends NotificationListenerService {
}