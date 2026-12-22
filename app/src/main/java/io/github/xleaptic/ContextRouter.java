package io.github.xleaptic;

import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

import io.github.xleaptic.protocol.Gesture;

/**
 * 手势上下文路由器：每次手势事件到来时实时判断当前状态并执行对应动作。
 *   1. 眼镜态：单击拍照 / 双击开始录像 / 三击唤醒助手 / 长按停止录像，上下滑交回原绑定；
 *   2. 音乐播放中：上滑上一首、下滑下一首、单击播放/暂停；
 *   3. 音乐暂停或无音乐：上滑/下滑屏幕滚动，双击点屏幕中心，单击播放/暂停；
 *   4. 息屏、锁屏或无障碍不可用时，滑动/点屏自动降级为媒体键。
 * 预览页、手势未启用的判断在 RingSession 中先于本类执行。
 */
final class ContextRouter {
    enum Mode { GLASSES, MUSIC_PLAYING, MUSIC_PAUSED }

    private ContextRouter() {}

    static Mode mode(GlassesMode glasses, MediaState media, String foregroundPackage) {
        if (glasses.active()) return Mode.GLASSES;
        return media.musicPlaying(foregroundPackage) ? Mode.MUSIC_PLAYING : Mode.MUSIC_PAUSED;
    }

    /** 返回 true 表示手势已被消费；返回 false 时继续走原「手势与动作」绑定。 */
    static boolean handle(Mode mode, Gesture gesture, Context context, RingControlService service) {
        if (mode == null || gesture == null) return false;
        switch (mode) {
            case GLASSES:
                switch (gesture) {
                    case SINGLE_TAP:
                    case DOUBLE_TAP:
                    case TRIPLE_TAP:
                    case LONG_PRESS:
                        broadcast(context, gesture);
                        return true;
                    default:
                        return false;
                }
            case MUSIC_PLAYING:
                switch (gesture) {
                    case SINGLE_TAP:
                        GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                        return true;
                    case SWIPE_UP:
                        GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                        return true;
                    case SWIPE_DOWN:
                        GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_NEXT);
                        return true;
                    default:
                        return false;
                }
            case MUSIC_PAUSED:
                switch (gesture) {
                    case SWIPE_UP:
                        if (swipe(service, true)) return true;
                        GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                        return true;
                    case SWIPE_DOWN:
                        if (swipe(service, false)) return true;
                        GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_NEXT);
                        return true;
                    case DOUBLE_TAP:
                        if (tapCenter(service)) return true;
                        GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                        return true;
                    case SINGLE_TAP:
                        GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                        return true;
                    default:
                        return false;
                }
        }
        return false;
    }

    /** 眼镜态下上下滑保持原绑定；用户未单独绑定时，按音乐/滑屏规则兜底。 */
    static void handleGlassesSwipe(Gesture gesture, Context context, RingControlService service, boolean musicPlaying) {
        if (gesture == Gesture.SWIPE_UP) {
            if (!musicPlaying && swipe(service, true)) return;
            GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        } else if (gesture == Gesture.SWIPE_DOWN) {
            if (!musicPlaying && swipe(service, false)) return;
            GestureActions.media(context, KeyEvent.KEYCODE_MEDIA_NEXT);
        }
    }

    private static boolean swipe(RingControlService service, boolean up) {
        return service != null && service.isUnlocked() && service.swipeScreen(up);
    }

    private static boolean tapCenter(RingControlService service) {
        return service != null && service.isUnlocked() && service.tapCenter();
    }

    static void broadcast(Context context, Gesture gesture) {
        context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                .setPackage(GlassesMode.XIAOLINK_PACKAGE)
                .putExtra("gesture", gesture.name()));
    }
}