package io.github.xleaptic;

import android.app.ActivityManager;
import android.content.Context;
import android.util.Log;

/** 隐藏最近任务卡片开关：运行时通过 AppTask.setExcludeFromRecents 动态生效。 */
final class RecentsPreference {
    private static final String TAG = "Xleaptic";
    private static final String PREFS = "app_settings";
    private static final String KEY_HIDE = "hide_recents";

    private RecentsPreference() {}

    static boolean isHidden(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HIDE, true);
    }

    static void setHidden(Context context, boolean hidden) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HIDE, hidden).apply();
        apply(context);
    }

    static void apply(Context context) {
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            if (manager == null) return;
            boolean hidden = isHidden(context);
            for (ActivityManager.AppTask task : manager.getAppTasks()) {
                try { task.setExcludeFromRecents(hidden); }
                catch (RuntimeException ignored) {}
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "apply recents preference failed", e);
        }
    }
}