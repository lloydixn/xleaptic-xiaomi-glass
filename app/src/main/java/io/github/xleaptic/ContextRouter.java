package io.github.xleaptic;

import android.content.Context;
import android.content.Intent;

import io.github.xleaptic.protocol.Gesture;

/**
 * 手势场景路由器：根据当前状态选择三个独立场景之一。
 *   GLASSES     眼镜 ACL 已连接且 XiaoLink 会话心跳就绪
 *   SHORT_VIDEO 自动切换开启且前台是短视频/信息流 App；未知前台且未播放音乐时回退到此场景
 *   MUSIC       音乐 App 在前台（优先于音乐播放状态）或后台音乐正在播放
 * 只做场景选择与手势广播，不改变戒指原始触控模式或系统触控。
 */
final class ContextRouter {
    private ContextRouter() {}

    static GestureSchemes.Scene scene(GlassesMode glasses, boolean musicPlaying,
                                      String foregroundPackage, Context context) {
        boolean glassesActive = glasses != null && glasses.active();
        boolean autoSwitch = GestureSchemes.autoSwitch(context);
        GestureSchemes.Scene current = GestureSchemes.currentScene(context);
        return route(glassesActive, autoSwitch, current, musicPlaying, foregroundPackage);
    }

    /** 纯逻辑路由，便于单测。 */
    static GestureSchemes.Scene route(boolean glassesActive, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, boolean musicPlaying,
                                      String foregroundPackage) {
        if (glassesActive) return GestureSchemes.Scene.GLASSES;
        if (!autoSwitch) return currentScene == null ? GestureSchemes.Scene.MUSIC : currentScene;
        // 先按前台 App 精确判定：音乐 App 永远优先，其次短视频/信息流。
        if (MediaState.isMusicPackage(foregroundPackage)) return GestureSchemes.Scene.MUSIC;
        if (MediaState.isShortVideoPackage(foregroundPackage)) return GestureSchemes.Scene.SHORT_VIDEO;
        // 桌面/Launcher 固定回退音乐方案：双击可打开网易云等音乐 App，不会误触短视频滑屏。
        if (MediaState.isLauncherPackage(foregroundPackage)) return GestureSchemes.Scene.MUSIC;
        if (musicPlaying) return GestureSchemes.Scene.MUSIC;
        // 其他未知前台且没有音乐在播：回退到短视频/滑动方案，兼容未收录的短剧、信息流与海外版 App。
        return GestureSchemes.Scene.SHORT_VIDEO;
    }

    static boolean requiresMusicState(GlassesMode glasses, String foregroundPackage, Context context) {
        boolean glassesActive = glasses != null && glasses.active();
        boolean autoSwitch = GestureSchemes.autoSwitch(context);
        GestureSchemes.Scene current = GestureSchemes.currentScene(context);
        return requiresMusicState(glassesActive, autoSwitch, current, foregroundPackage);
    }

    /** 只有眼镜场景（AUTO_SWIPE）或未知前台需要查询媒体播放状态；已知音乐/短视频/桌面可跳过 MediaSession 查询。 */
    static boolean requiresMusicState(boolean glassesActive, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, String foregroundPackage) {
        if (glassesActive) return true;
        if (!autoSwitch) return currentScene == GestureSchemes.Scene.GLASSES;
        return !MediaState.isMusicPackage(foregroundPackage)
                && !MediaState.isShortVideoPackage(foregroundPackage)
                && !MediaState.isLauncherPackage(foregroundPackage);
    }

    static void broadcast(Context context, Gesture gesture) {
        if (gesture == null) return;
        context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                .setPackage(GlassesMode.XIAOLINK_PACKAGE)
                .putExtra("gesture", gesture.name()));
    }
}