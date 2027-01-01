package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.xleaptic.GestureActions.Action;
import io.github.xleaptic.protocol.Gesture;

/**
 * 三个独立手势方案：小米 AI 眼镜专属、日常音乐控制、日常短视频控制。
 * 仅保存「戒指手势 -> 动作」映射，不改变戒指原始触控模式，也不干涉系统触控功能。
 */
final class GestureSchemes {
    enum Scene {
        GLASSES("glasses", "小米 AI 眼镜专属触控", "息屏/锁屏（含 AOD）或非视频、桌面作用域时生效"),
        MUSIC("daily_music", "日常 · 音乐控制", "音乐 App 在前台，或用户作用域命中音乐方案"),
        SHORT_VIDEO("daily_shortvideo", "日常 · 短视频控制", "短视频/信息流 App 在前台，或用户作用域命中视频方案"),
        DESKTOP("desktop", "桌面方案", "系统桌面且没有音乐播放会话（播放或暂停）");

        final String id, label, condition;
        Scene(String id, String label, String condition) {
            this.id = id;
            this.label = label;
            this.condition = condition;
        }
    }

    private static final String PREFS = "gesture_scenarios";
    private static final String KEY_AUTO = "auto_switch";
    private static final String KEY_CURRENT = "current_scene";

    private GestureSchemes() {}

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean autoSwitch(Context context) {
        return preferences(context).getBoolean(KEY_AUTO, true);
    }

    static void setAutoSwitch(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_AUTO, enabled).apply();
    }

    static Scene currentScene(Context context) {
        String raw = preferences(context).getString(KEY_CURRENT, Scene.GLASSES.id);
        return sceneById(raw);
    }

    static void setCurrentScene(Context context, Scene scene) {
        preferences(context).edit().putString(KEY_CURRENT, scene.id).apply();
    }

    static Scene sceneById(String id) {
        for (Scene scene : Scene.values()) if (scene.id.equals(id)) return scene;
        return Scene.GLASSES;
    }

    static String key(Scene scene, Gesture gesture) {
        return scene.id + "." + gesture.name();
    }

    static Action action(Context context, Scene scene, Gesture gesture) {
        String raw = preferences(context).getString(key(scene, gesture), null);
        if (raw != null) {
            try {
                Action stored = Action.valueOf(raw);
                if (isActionAvailable(scene, stored)) return stored;
            } catch (IllegalArgumentException ignored) {}
        }
        return defaultAction(scene, gesture);
    }

    /** 播放时切歌/否则滑屏的自适应动作只在眼镜专属场景提供，日常场景不再显示也不允许生效。 */
    static boolean isActionAvailable(Scene scene, Action action) {
        if (action == null) return false;
        if (scene == Scene.GLASSES) return true;
        return action != Action.AUTO_SWIPE_UP && action != Action.AUTO_SWIPE_DOWN;
    }

    static Action[] availableActions(Scene scene) {
        if (scene == Scene.GLASSES) return Action.values();
        java.util.ArrayList<Action> list = new java.util.ArrayList<>();
        for (Action action : Action.values()) if (isActionAvailable(scene, action)) list.add(action);
        return list.toArray(new Action[0]);
    }

    static String argument(Context context, Scene scene, Gesture gesture) {
        return preferences(context).getString(key(scene, gesture) + ".argument", defaultArgument(scene, gesture));
    }

    static String label(Context context, Scene scene, Gesture gesture) {
        String raw = preferences(context).getString(key(scene, gesture), null);
        Action action = action(context, scene, gesture);
        // 旧配置里日常场景若残留 AUTO_SWIPE，忽略其旧标签，按回退后的默认动作显示。
        if (raw != null && !raw.equals(action.name())) return action.label;
        String custom = preferences(context).getString(key(scene, gesture) + ".label", null);
        if (custom != null && !custom.isEmpty()) return custom;
        return action.label;
    }

    static int coordinate(Context context, Scene scene, Gesture gesture, String axis, int fallback) {
        return preferences(context).getInt(key(scene, gesture) + "." + axis, fallback);
    }

    static void set(Context context, Scene scene, Gesture gesture, Action action,
                    String argument, String label, Integer x, Integer y) {
        String key = key(scene, gesture);
        SharedPreferences.Editor edit = preferences(context).edit()
                .putString(key, action.name())
                .putString(key + ".label", label == null ? action.label : label);
        if (argument != null) edit.putString(key + ".argument", argument);
        else edit.remove(key + ".argument");
        if (x != null && y != null) edit.putInt(key + ".x", x).putInt(key + ".y", y);
        else edit.remove(key + ".x").remove(key + ".y");
        edit.apply();
    }

    static void resetScene(Context context, Scene scene) {
        SharedPreferences.Editor edit = preferences(context).edit();
        for (Gesture gesture : Gesture.values()) {
            String key = key(scene, gesture);
            edit.remove(key).remove(key + ".argument").remove(key + ".label")
                    .remove(key + ".x").remove(key + ".y");
        }
        edit.apply();
    }

    static String defaultArgument(Scene scene, Gesture gesture) {
        return null;
    }

    static Action defaultAction(Scene scene, Gesture gesture) {
        switch (scene) {
            case GLASSES:
                switch (gesture) {
                    case SINGLE_TAP: return Action.PLAY;
                    case DOUBLE_TAP: return Action.GLASSES_PHOTO;
                    case TRIPLE_TAP: return Action.GLASSES_RECORD_START;
                    case LONG_PRESS: return Action.GLASSES_RECORD_STOP;
                    case SWIPE_UP: return Action.AUTO_SWIPE_UP;
                    case SWIPE_DOWN: return Action.AUTO_SWIPE_DOWN;
                }
                break;
            case MUSIC:
                switch (gesture) {
                    case SINGLE_TAP: return Action.PLAY;
                    case DOUBLE_TAP: return Action.NEXT;
                    case TRIPLE_TAP: return Action.PREVIOUS;
                    case LONG_PRESS: return Action.NONE;
                    case SWIPE_UP: return Action.LOUDER;
                    case SWIPE_DOWN: return Action.QUIETER;
                }
                break;
            case SHORT_VIDEO:
                switch (gesture) {
                    case SINGLE_TAP: return Action.PLAY;
                    case DOUBLE_TAP: return Action.LIKE;
                    case TRIPLE_TAP: return Action.NONE;
                    case LONG_PRESS: return Action.NONE;
                    case SWIPE_UP: return Action.NEXT_VIDEO;
                    case SWIPE_DOWN: return Action.PREV_VIDEO;
                }
                break;
            case DESKTOP:
                // 桌面方案 6 个手势均可由用户绑定为「打开指定应用」，默认不执行动作。
                return Action.NONE;
        }
        return Action.NONE;
    }

    static String gestureLabel(Gesture gesture) {
        switch (gesture) {
            case SWIPE_UP: return "上滑";
            case SWIPE_DOWN: return "下滑";
            case SINGLE_TAP: return "单击";
            case DOUBLE_TAP: return "双击";
            case TRIPLE_TAP: return "三击";
            case LONG_PRESS: return "长按";
            default: return gesture.name();
        }
    }

    static String summary(Context context, Scene scene) {
        switch (scene) {
            case GLASSES:
                return "双击 " + label(context, scene, Gesture.DOUBLE_TAP)
                        + " · 三击 " + label(context, scene, Gesture.TRIPLE_TAP)
                        + " · 长按 " + label(context, scene, Gesture.LONG_PRESS);
            case MUSIC:
                return "双击 " + label(context, scene, Gesture.DOUBLE_TAP)
                        + " · 三击 " + label(context, scene, Gesture.TRIPLE_TAP)
                        + " · 上滑 " + label(context, scene, Gesture.SWIPE_UP);
            case SHORT_VIDEO:
                return "双击 " + label(context, scene, Gesture.DOUBLE_TAP)
                        + " · 上滑 " + label(context, scene, Gesture.SWIPE_UP)
                        + " · 下滑 " + label(context, scene, Gesture.SWIPE_DOWN);
            case DESKTOP: {
                StringBuilder summary = new StringBuilder();
                for (Gesture gesture : Gesture.values()) {
                    Action action = action(context, scene, gesture);
                    if (action == Action.NONE) continue;
                    if (summary.length() > 0) summary.append(" · ");
                    summary.append(gestureLabel(gesture)).append(' ').append(label(context, scene, gesture));
                }
                return summary.length() == 0 ? "6 个手势均可绑定打开指定应用" : summary.toString();
            }
        }
        return "";
    }
}