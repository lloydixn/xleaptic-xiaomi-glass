package io.github.xleaptic;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

import io.github.xleaptic.protocol.Gesture;

/**
 * 手势场景路由器（纯路由，不改动日常方案的手势槽位，也不改变戒指原生触控模式）：
 *   手动模式（!autoSwitch）  最高优先，直接返回手动选定的方案
 *   眼镜未激活（!glassesActive）  走本线原日常路由 routeDaily（音乐/视频/桌面/兜底）
 *   眼镜已激活（glassesActive = 眼镜 ACL 连接且 XiaoLink 后台心跳就绪）且开启自动切换：
 *     1. 息屏（含 AOD 非交互态）或锁屏未解锁 -> GLASSES
 *     2. 亮屏已解锁，前台命中视频作用域 -> SHORT_VIDEO
 *     3. 亮屏已解锁，桌面场景（系统桌面，或未命中音乐作用域的桌面自定义作用域）-> 有音乐会话（播放中或暂停在后台）走 MUSIC，否则 DESKTOP
 *     4. 音乐作用域 App（优先于桌面自定义作用域）、以及其它未命中视频/桌面作用域的 App -> 保持 GLASSES
 */
final class ContextRouter {
    private ContextRouter() {}

    /** 手机屏幕不可交互（息屏或 AOD Doze）或处于锁屏未解锁界面时返回 true。 */
    static boolean isScreenOffOrLocked(Context context) {
        if (context == null) return false;
        try {
            PowerManager power = context.getSystemService(PowerManager.class);
            if (power != null && !power.isInteractive()) return true;
        } catch (RuntimeException ignored) {}
        try {
            KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
            if (keyguard != null && keyguard.isKeyguardLocked()) return true;
        } catch (RuntimeException ignored) {}
        return false;
    }

    static GestureSchemes.Scene scene(GlassesMode glasses, boolean musicPlaying, boolean musicSessionActive,
                                      String foregroundPackage, Context context, SchemeScope.Match scope) {
        boolean glassesActive = glasses != null && glasses.active();
        boolean screenGlasses = glassesActive && isScreenOffOrLocked(context);
        boolean launcher = MediaState.isLauncherPackage(foregroundPackage);
        boolean desktop = scope != null && scope.desktop;
        boolean music = scope != null && scope.music;
        boolean video = scope != null && scope.video;
        return route(glassesActive, screenGlasses, GestureSchemes.autoSwitch(context),
                GestureSchemes.currentScene(context), musicPlaying, musicSessionActive,
                launcher, desktop, music, video);
    }

    /**
     * 纯逻辑路由（可注入作用域匹配结果），规则见类注释。
     * 注意：screenGlasses（息屏含 AOD 或锁屏）只在 glassesActive 为 true 时参与判断；
     * glassesActive 为 false 时绝不检查屏幕锁屏与 XiaoLink 后台状态，直接走本线日常路由。
     */
    static GestureSchemes.Scene route(boolean glassesActive, boolean screenGlasses, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, boolean musicPlaying,
                                      boolean musicSessionActive, boolean launcher, boolean desktopScopeMatch,
                                      boolean musicScopeMatch, boolean videoScopeMatch) {
        if (!autoSwitch) return currentScene == null ? GestureSchemes.Scene.MUSIC : currentScene;
        if (!glassesActive) {
            return routeDaily(true, currentScene, musicPlaying, musicSessionActive,
                    launcher, desktopScopeMatch, musicScopeMatch, videoScopeMatch);
        }
        if (screenGlasses) return GestureSchemes.Scene.GLASSES;
        if (videoScopeMatch) return GestureSchemes.Scene.SHORT_VIDEO;
        if (launcher || (desktopScopeMatch && !musicScopeMatch)) {
            return musicSessionActive ? GestureSchemes.Scene.MUSIC : GestureSchemes.Scene.DESKTOP;
        }
        return GestureSchemes.Scene.GLASSES;
    }

    /** 非眼镜日常路由（内置名单），供眼镜未连接/未就绪时与单元测试使用。 */
    static GestureSchemes.Scene routeDaily(boolean autoSwitch, GestureSchemes.Scene currentScene,
                                           boolean musicPlaying, String foregroundPackage) {
        return routeDaily(autoSwitch, currentScene, musicPlaying, musicPlaying,
                MediaState.isLauncherPackage(foregroundPackage), false,
                MediaState.isMusicPackage(foregroundPackage), MediaState.isShortVideoPackage(foregroundPackage));
    }

    static GestureSchemes.Scene routeDaily(boolean autoSwitch, GestureSchemes.Scene currentScene,
                                           boolean musicPlaying,
                                           boolean launcher, boolean desktopScopeMatch,
                                           boolean musicScopeMatch, boolean videoScopeMatch) {
        return routeDaily(autoSwitch, currentScene, musicPlaying, musicPlaying,
                launcher, desktopScopeMatch, musicScopeMatch, videoScopeMatch);
    }

    /** 非眼镜日常路由（mi 线原非眼镜分支，逐行保留原优先级）。 */
    static GestureSchemes.Scene routeDaily(boolean autoSwitch, GestureSchemes.Scene currentScene,
                                           boolean musicPlaying, boolean musicSessionActive,
                                           boolean launcher, boolean desktopScopeMatch,
                                           boolean musicScopeMatch, boolean videoScopeMatch) {
        if (!autoSwitch) return currentScene == null ? GestureSchemes.Scene.MUSIC : currentScene;
        if (launcher && !musicSessionActive) return GestureSchemes.Scene.DESKTOP;
        if (musicScopeMatch) return GestureSchemes.Scene.MUSIC;
        if (videoScopeMatch) return GestureSchemes.Scene.SHORT_VIDEO;
        if (desktopScopeMatch && !musicSessionActive) return GestureSchemes.Scene.DESKTOP;
        if (musicPlaying || musicSessionActive) return GestureSchemes.Scene.MUSIC;
        return GestureSchemes.Scene.SHORT_VIDEO;
    }

    static boolean requiresMusicState(GlassesMode glasses, String foregroundPackage, Context context) {
        return requiresMusicState(glasses, SchemeScope.match(context, foregroundPackage), context);
    }

    static boolean requiresMusicState(GlassesMode glasses, SchemeScope.Match scope, Context context) {
        boolean glassesActive = glasses != null && glasses.active();
        if (glassesActive) return true;
        if (!GestureSchemes.autoSwitch(context)) {
            return GestureSchemes.currentScene(context) == GestureSchemes.Scene.GLASSES;
        }
        // 桌面/桌面作用域/未知前台需要知道是否存在音乐会话（播放或暂停），桌面让位给音乐方案。
        return scope == null || (!scope.music && !scope.video);
    }

    static boolean requiresMusicState(boolean glassesActive, boolean autoSwitch,
                                      GestureSchemes.Scene currentScene, String foregroundPackage) {
        if (glassesActive) return true;
        if (!autoSwitch) return currentScene == GestureSchemes.Scene.GLASSES;
        return !MediaState.isMusicPackage(foregroundPackage)
                && !MediaState.isShortVideoPackage(foregroundPackage);
    }

    /**
     * 三态录像状态预过滤：只在 XiaoLink 录像状态明确已知（recording 非 null）时，
     * 跳过三类 XiaoLink 必然拒绝并会触发手机扬声器 NACK 蜂鸣的操作（录像中拍照、录像中开录、未录像停录）；
     * recording 为 null（旧版 XiaoLink 未发字段或心跳过期）时一律返回 false 放行。
     */
    static boolean suppressGlassesAction(GestureActions.Action action, Boolean recording) {
        if (action == null || recording == null) return false;
        if (action == GestureActions.Action.GLASSES_RECORD_STOP) return !recording;
        if (action == GestureActions.Action.GLASSES_RECORD_START || action == GestureActions.Action.GLASSES_PHOTO) {
            return recording;
        }
        return false;
    }

    static void broadcast(Context context, Gesture gesture) {
        if (gesture == null) return;
        context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                .setPackage(GlassesMode.XIAOLINK_PACKAGE)
                .putExtra("gesture", gesture.name()));
    }
}
