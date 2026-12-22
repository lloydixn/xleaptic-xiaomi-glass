package io.github.xleaptic;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.widget.Toast;

import io.github.xleaptic.protocol.Gesture;

/**
 * 手势上下文路由器：每次手势事件到来时实时判断当前状态并执行对应动作。
 *
 * 小米 AI 眼镜专属态（眼镜蓝牙已连接且 XiaoLink 会话心跳就绪）：
 *   单击 = 播放/暂停
 *   双击 = 拍照
 *   三击 = 开始录像
 *   长按 = 结束录像
 *
 * 日常态（眼镜未连接或 XiaoLink 未就绪）：
 *   单击 = 播放/暂停
 *   双击 = 点按屏幕中心
 *   三击 = 让手机响一声
 *   长按 = 相机快门（需先在「手势与动作」里配置一次相机应用与快门坐标）
 *
 * 上下滑（两种状态共用）：
 *   音乐播放中：上滑 = 上一首，下滑 = 下一首
 *   音乐暂停/无音乐：上滑 = 屏幕上滑，下滑 = 屏幕下滑
 *   息屏、锁屏或无障碍不可用时，滑屏自动降级为媒体键上一首/下一首
 */
final class ContextRouter {
    enum Mode { GLASSES, DAILY_MUSIC_PLAYING, DAILY_MUSIC_PAUSED }

    private ContextRouter() {}

    static Mode mode(GlassesMode glasses, boolean musicPlaying) {
        if (glasses.active()) return Mode.GLASSES;
        return musicPlaying ? Mode.DAILY_MUSIC_PLAYING : Mode.DAILY_MUSIC_PAUSED;
    }

    /** 返回 true 表示手势已被消费。 */
    static boolean handle(Mode mode, boolean musicPlaying, Gesture gesture, Context context,
                          RingControlService service, String address) {
        if (mode == null || gesture == null) return false;
        if (mode == Mode.GLASSES) {
            switch (gesture) {
                case SINGLE_TAP:
                    GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                    return true;
                case DOUBLE_TAP:
                case TRIPLE_TAP:
                case LONG_PRESS:
                    broadcast(context, gesture);
                    return true;
                case SWIPE_UP:
                case SWIPE_DOWN:
                    handleSwipe(gesture, musicPlaying, context, service);
                    return true;
                default:
                    return false;
            }
        }

        // 日常手势方案
        switch (gesture) {
            case SINGLE_TAP:
                GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                return true;
            case DOUBLE_TAP:
                if (service != null) service.performTouch(GestureActions.Action.TAP, null, 50, 50);
                return true;
            case TRIPLE_TAP:
                GestureActions.sound(context);
                return true;
            case LONG_PRESS:
                shutter(context, service, address);
                return true;
            case SWIPE_UP:
            case SWIPE_DOWN:
                handleSwipe(gesture, musicPlaying, context, service);
                return true;
            default:
                return false;
        }
    }

    private static void handleSwipe(Gesture gesture, boolean musicPlaying, Context context, RingControlService service) {
        if (gesture == Gesture.SWIPE_UP) {
            if (musicPlaying) {
                GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                return;
            }
            if (service != null && service.isUnlocked() && service.swipeScreen(true)) return;
            GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        } else if (gesture == Gesture.SWIPE_DOWN) {
            if (musicPlaying) {
                GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_NEXT);
                return;
            }
            if (service != null && service.isUnlocked() && service.swipeScreen(false)) return;
            GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_NEXT);
        }
    }

    private static void shutter(Context context, RingControlService service, String address) {
        SharedPreferences prefs = GestureActions.preferences(context);
        String key = address + "." + Gesture.LONG_PRESS;
        String camera = prefs.getString("shutter.package", prefs.getString(key + ".argument", null));
        int x = prefs.getInt("shutter.x", prefs.getInt(key + ".x", 50));
        int y = prefs.getInt("shutter.y", prefs.getInt(key + ".y", 50));
        if (camera == null || camera.isEmpty()) {
            Toast.makeText(context, "请先在「手势与动作」任一行选择一次「相机快门」并校准坐标", Toast.LENGTH_LONG).show();
            return;
        }
        if (service != null) service.performTouch(GestureActions.Action.SHUTTER, camera, x, y);
    }

    static void broadcast(Context context, Gesture gesture) {
        context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                .setPackage(GlassesMode.XIAOLINK_PACKAGE)
                .putExtra("gesture", gesture.name()));
    }
}