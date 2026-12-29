package io.github.xleaptic;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.MessagingAppKind;
import io.github.xleaptic.protocol.ReminderProtocol;

/**
 * Message reminder path. T37: uses {@link RingClient#pushAppMessage} so ANCS+114 share one queue kick.
 */
final class MessageReminderCoordinator {
    private static final String TAG = "XleapticMsgReminder";
    private static final long DEDUPE_MS = 8_000L;
    private static MessageReminderCoordinator instance;

    static MessageReminderCoordinator get(Context context) {
        if (instance == null) instance = new MessageReminderCoordinator(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final ReminderSettings settings;
    private final Map<String, Long> recent = new HashMap<>();

    private MessageReminderCoordinator(Context context) {
        this.context = context;
        this.settings = new ReminderSettings(context);
    }

    void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (!settings.messageEnabled()) return;
        if (sbn.isOngoing()) return;
        String pkg = sbn.getPackageName();
        if (pkg == null || pkg.equals(context.getPackageName())) return;
        MessagingAppKind kind = MessagingAppKind.forPackage(pkg);
        if (kind == null || !kind.listensToSystemNotification) return;
        if (!settings.appEnabled(kind.hostKey)) return;

        Notification n = sbn.getNotification();
        if (n == null) return;
        Parsed parsed = parse(n.extras, n.tickerText);
        String display = ReminderProtocol.messageDisplayText(parsed.title, parsed.text);
        if (display == null || display.isEmpty()) return;

        String dedupeKey = pkg + "|" + display;
        long now = System.currentTimeMillis();
        prune(now);
        Long prev = recent.get(dedupeKey);
        if (prev != null && now - prev < DEDUPE_MS) {
            Log.d(TAG, "skip duplicate notification");
            return;
        }
        recent.put(dedupeKey, now);

        RingSession session = RingSession.get(context);
        RingClient.State st = session.state();
        if (st != RingClient.State.READY && st != RingClient.State.SYNCING) {
            Log.w(TAG, "skip message push: ring not connected phase=" + st);
            return;
        }
        boolean ok = session.client.pushAppMessage(kind, display);
        Log.i(TAG, "message push kind=" + kind.hostKey + " ok=" + ok + " text=" + display);
    }

    private void prune(long now) {
        recent.entrySet().removeIf(e -> now - e.getValue() > DEDUPE_MS * 4);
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
