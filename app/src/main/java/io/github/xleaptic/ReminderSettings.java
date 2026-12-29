package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

/** Prefs for call / message reminders. Call key matches original {@code ring_call_reminder_enabled}. */
final class ReminderSettings {
    private static final String PREFS = "ring_reminders";
    private static final String CALL = "ring_call_reminder_enabled";
    private static final String MESSAGE = "ring_message_reminder_enabled";
    private static final String APP_PREFIX = "ring_msg_";

    private final SharedPreferences prefs;

    ReminderSettings(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    boolean callEnabled() {
        return prefs.getBoolean(CALL, false);
    }

    void setCallEnabled(boolean enabled) {
        prefs.edit().putBoolean(CALL, enabled).apply();
    }

    boolean messageEnabled() {
        return prefs.getBoolean(MESSAGE, false);
    }

    void setMessageEnabled(boolean enabled) {
        prefs.edit().putBoolean(MESSAGE, enabled).apply();
    }

    /** Per-app gate; default true so master switch alone enables listed apps. */
    boolean appEnabled(String hostKey) {
        return prefs.getBoolean(APP_PREFIX + hostKey, true);
    }

    void setAppEnabled(String hostKey, boolean enabled) {
        prefs.edit().putBoolean(APP_PREFIX + hostKey, enabled).apply();
    }
}
