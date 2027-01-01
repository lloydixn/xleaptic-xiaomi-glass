package io.github.xleaptic;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.nio.charset.StandardCharsets;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.MessagingAppKind;
import io.github.xleaptic.protocol.ReminderProtocol;

/**
 * Message reminder path. T37: uses {@link RingClient#pushAppMessage} so ANCS+114 share one queue kick.
 * T48:
 * - 去重改为 sbn.key + 文本包含更新识别（治复制验证码后同条短信二次震动）+ 同 key 4s 节流；
 * - 电话类通知（category=call / 电话包名）不走消息推送（治接听停震后又被通话中通知震一轮）；
 * - UTF-8 字节安全截断到 MESSAGE_MAX_UTF8_BYTES，控制 11 字节分片数，降低串行写延迟；
 * - 提醒帧在 RingClient 走高优队列且不再触发假 SYNCING；
 * - 日志脱敏（不再打印通知正文与手机号明文）。
 */
final class MessageReminderCoordinator {
    private static final String TAG = "XleapticMsgReminder";
    private static final String T48_TAG = "T48_SMS";
    private static final String FILTER_TAG = "T48_FILTER";
    /** T48: mi 版=false（不启用 vivo 抖音/媒体通知过滤）；other oem 版=true（启用 L2-L5 漏斗）。 */
    private static final boolean ENABLE_MEDIA_FILTER = false;

    private static MessageReminderCoordinator instance;

    static MessageReminderCoordinator get(Context context) {
        if (instance == null) instance = new MessageReminderCoordinator(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final ReminderSettings settings;
    private final ReminderPolicy.Deduper deduper = new ReminderPolicy.Deduper();

    private MessageReminderCoordinator(Context context) {
        this.context = context;
        this.settings = new ReminderSettings(context);
    }

    void onNotificationPosted(StatusBarNotification sbn) {
        onNotificationPosted(sbn, null);
    }

    void onNotificationPosted(StatusBarNotification sbn, NotificationListenerService.RankingMap rankingMap) {
        if (sbn == null) return;
        if (!settings.messageEnabled()) return;
        if (sbn.isOngoing()) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(context.getPackageName())) return;

        Notification n = sbn.getNotification();
        if (n == null) return;
        // T48: 电话/通话通知统一交给来电提醒协调器处理，不再走「其他」消息推送重复震动。
        if (ReminderPolicy.isCallOrDialerNotification(pkg, n.category)) {
            Log.i(T48_TAG, "skip call notification as message pkg=" + pkg);
            return;
        }

        MessagingAppKind kind = MessagingAppKind.forPackage(pkg);
        if (kind == null || !kind.listensToSystemNotification) return;
        if (!settings.appEnabled(kind.hostKey)) return;

        Parsed parsed = parse(n.extras, n.tickerText);
        String display = ReminderProtocol.messageDisplayText(parsed.title, parsed.text);
        if (display == null || display.isEmpty()) return;

        if (ENABLE_MEDIA_FILTER) {
            int importance = -1;
            if (rankingMap != null) {
                try {
                    NotificationListenerService.Ranking r = new NotificationListenerService.Ranking();
                    if (rankingMap.getRanking(sbn.getKey(), r)) importance = r.getImportance();
                } catch (RuntimeException ignored) {}
            }
            Bundle extras = n.extras;
            Object templateObj = extras == null ? null : extras.get("android.template");
            String template = templateObj == null ? null : String.valueOf(templateObj);
            boolean hasMediaSession = extras != null && extras.containsKey("android.mediaSession");
            String drop = ReminderPolicy.mediaFilterDropReason(pkg, n.flags, n.category, template,
                    hasMediaSession, importance, parsed.title, parsed.text);
            if (drop != null) {
                String ch = null;
                try { ch = n.getChannelId(); } catch (RuntimeException ignored) {}
                Log.i(FILTER_TAG, "drop pkg=" + pkg + " reason=" + drop + " ch=" + ch
                        + " cat=" + n.category + " imp=" + importance + " flags=0x"
                        + Integer.toHexString(n.flags));
                return;
            }
        }

        boolean onlyAlertOnce = (n.flags & Notification.FLAG_ONLY_ALERT_ONCE) != 0;
        long nowElapsed = SystemClock.elapsedRealtime();
        if (!deduper.shouldRemind(pkg, sbn.getKey(), display, onlyAlertOnce, nowElapsed)) {
            Log.i(TAG, "skip duplicate or content-update notification");
            return;
        }

        RingSession session = RingSession.get(context);
        RingClient.State st = session.state();
        if (st != RingClient.State.READY && st != RingClient.State.SYNCING) {
            Log.w(TAG, "skip message push: ring not connected phase=" + st);
            return;
        }
        String out = ReminderPolicy.truncateForPush(display, ReminderPolicy.MESSAGE_MAX_UTF8_BYTES);
        long t0 = SystemClock.elapsedRealtime();
        boolean ok = session.client.pushAppMessage(kind, out);
        long handleMs = SystemClock.elapsedRealtime() - t0;
        long postAgeMs = sbn.getPostTime() > 0 ? System.currentTimeMillis() - sbn.getPostTime() : -1L;
        // 脱敏：不输出正文，只输出长度与耗时，便于区分「系统晚投递(postAgeMs)」与「下发耗时(enqueueHandleMs)」。
        Log.i(T48_TAG, "msg push kind=" + kind.hostKey + " pkg=" + pkg + " ok=" + ok
                + " chars=" + out.length() + " utf8Bytes=" + out.getBytes(StandardCharsets.UTF_8).length
                + " postAgeMs=" + postAgeMs + " enqueueHandleMs=" + handleMs);
    }

    static final class Parsed {
        final String title;
        final String text;
        Parsed(String title, String text) {
            this.title = title;
            this.text = text;
        }
    }

    static Parsed parse(Bundle extras, CharSequence tickerText) {
        if (extras == null) {
            String t = trimToNull(tickerText);
            return new Parsed(null, t);
        }
        String title = charSeq(extras, Notification.EXTRA_TITLE);
        String text = charSeq(extras, Notification.EXTRA_TEXT);
        if (isBlank(text)) text = charSeq(extras, Notification.EXTRA_BIG_TEXT);
        if (isBlank(text)) text = charSeq(extras, Notification.EXTRA_INFO_TEXT);
        if (isBlank(text)) text = charSeq(extras, Notification.EXTRA_SUMMARY_TEXT);
        if (isBlank(title)) title = charSeq(extras, Notification.EXTRA_CONVERSATION_TITLE);
        if (isBlank(title)) title = charSeq(extras, Notification.EXTRA_SUB_TEXT);
        if (isBlank(text)) text = trimToNull(tickerText);
        return new Parsed(trimToNull(title), trimToNull(text));
    }

    private static String charSeq(Bundle extras, String key) {
        CharSequence cs = extras.getCharSequence(key);
        return cs == null ? null : cs.toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String trimToNull(CharSequence cs) {
        if (cs == null) return null;
        String s = cs.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
