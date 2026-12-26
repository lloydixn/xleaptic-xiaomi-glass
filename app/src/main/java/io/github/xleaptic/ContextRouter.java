package io.github.xleaptic;

import android.content.Context;
import android.content.Intent;

import io.github.xleaptic.protocol.Gesture;

/**
 * 手势场景路由器：根据当前状态选择四个方案之一。
 *   GLASSES     眼镜 ACL 已连接且 XiaoLink 会话心跳就绪
 *   MUSIC       音乐 App / 用户音乐作用域在前台，或后台音乐正在播放
 *   SHORT_VIDEO 短视频/信息流 App / 用户视频作用域在前台
 *   DESKTOP     系统桌面（或用户桌面作用域）在前台，且没有音乐正在播放
 * 只做场景选择与手势广播，不改变戒指原始触控模式或系统触控。
 */
final class ContextRouter {
    private ContextRouter() {}

    static GestureSchemes.Scene scene(GlassesMode glasses, boolean musicPlaying,
                                      String foregroundPackage, Context context) {
        return scene(glasses, musicPlaying, musicPlaying, foregroundPackage, context);
    }

    static GestureSchemes.Scene scene(GlassesMode glasses, boolean musicPlaying, boolean musicSessionActive,
                                      String foregroundPackage, Context context) {
        boolean glassesActive = glasses != null && glasses.active();
        if (glassesActive) return GestureSchemes.Scene.GLASSES;
        if (!GestureSchemes.autoSwitch(context)) {
            GestureSchemes.Scene current = GestureSchemes.currentScene(context);
            return current == null ? GestureSchemes.Scene.MUSIC : current;
        }
        boolean launcher = MediaState.isLauncherPackage(foregroundPackage);
        boolean desktop = SchemeScope.matches(context, GestureSchemes.Scene.DESKTOP, foregroundPackage);
        boolean music = SchemeScope.matches(context, GestureSchemes.Scene.MUSIC, foregroundPackage);
        boolean video = SchemeScope.matches(context, GestureSchemes.Scene.SHORT_VIDEO, foregroundPackage);
        return route(false, true, null, musicPlaying, musicSessionActive, launcher, desktop, music, video);
    }

    /** 纯逻辑路由（内置名单），便于单测。 */
    static GestureSchemes.Scene route(boolean glassesActive, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, boolean musicPlaying,
                                      String foregroundPackage) {
        return route(glassesActive, autoSwitch, currentScene, musicPlaying, musicPlaying,
                MediaState.isLauncherPackage(foregroundPackage), false,
                MediaState.isMusicPackage(foregroundPackage), MediaState.isShortVideoPackage(foregroundPackage));
    }

    /**
     * 纯逻辑路由（可注入作用域匹配结果）：
     * 系统桌面且没有音乐会话（播放或暂停） -> 桌面；音乐作用域 -> 音乐；视频作用域 -> 视频；
     * 用户额外加入桌面作用域的 App 在没有音乐会话时 -> 桌面；
     * 后台音乐会话存在 -> 音乐（保证桌面暂停后仍可单击恢复播放）；其余回退视频。
     */
    static GestureSchemes.Scene route(boolean glassesActive, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, boolean musicPlaying,
                                      boolean launcher, boolean desktopScopeMatch,
                                      boolean musicScopeMatch, boolean videoScopeMatch) {
        return route(glassesActive, autoSwitch, currentScene, musicPlaying, musicPlaying,
                launcher, desktopScopeMatch, musicScopeMatch, videoScopeMatch);
    }

    static GestureSchemes.Scene route(boolean glassesActive, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, boolean musicPlaying,
                                      boolean musicSessionActive, boolean launcher, boolean desktopScopeMatch,
                                      boolean musicScopeMatch, boolean videoScopeMatch) {
        if (glassesActive) return GestureSchemes.Scene.GLASSES;
        if (!autoSwitch) return currentScene == null ? GestureSchemes.Scene.MUSIC : currentScene;
        if (launcher && !musicSessionActive) return GestureSchemes.Scene.DESKTOP;
        if (musicScopeMatch) return GestureSchemes.Scene.MUSIC;
        if (videoScopeMatch) return GestureSchemes.Scene.SHORT_VIDEO;
        if (desktopScopeMatch && !musicSessionActive) return GestureSchemes.Scene.DESKTOP;
        if (musicPlaying || musicSessionActive) return GestureSchemes.Scene.MUSIC;
        return GestureSchemes.Scene.SHORT_VIDEO;
    }

    static boolean requiresMusicState(GlassesMode glasses, String foregroundPackage, Context context) {
        boolean glassesActive = glasses != null && glasses.active();
        boolean autoSwitch = GestureSchemes.autoSwitch(context);
        GestureSchemes.Scene current = GestureSchemes.currentScene(context);
        if (glassesActive) return true;
        if (!autoSwitch) return current == GestureSchemes.Scene.GLASSES;
        if (SchemeScope.matches(context, GestureSchemes.Scene.MUSIC, foregroundPackage)) return false;
        if (SchemeScope.matches(context, GestureSchemes.Scene.SHORT_VIDEO, foregroundPackage)) return false;
        // 桌面/桌面作用域/未知前台需要知道是否正在播放音乐：播放时桌面让位给音乐方案。
        return true;
    }

    static boolean requiresMusicState(boolean glassesActive, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, String foregroundPackage) {
        if (glassesActive) return true;
        if (!autoSwitch) return currentScene == GestureSchemes.Scene.GLASSES;
        return !MediaState.isMusicPackage(foregroundPackage)
                && !MediaState.isShortVideoPackage(foregroundPackage);
    }

    static void broadcast(Context context, Gesture gesture) {
        if (gesture == null) return;
        context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                .setPackage(GlassesMode.XIAOLINK_PACKAGE)
                .putExtra("gesture", gesture.name()));
    }
}