package io.github.xleaptic;

import android.content.Context;

/**
 * Real-time gesture scene snapshot for the gesture page. Uses the exact same routing function as
 * gesture handling ({@link ContextRouter#route}) so the card can never disagree with the action.
 */
final class SceneStatus {
    static final class Snapshot {
        final boolean autoSwitch, glassesActive;
        final GestureSchemes.Scene scene;
        final String basis;

        Snapshot(boolean autoSwitch, boolean glassesActive, GestureSchemes.Scene scene, String basis) {
            this.autoSwitch = autoSwitch;
            this.glassesActive = glassesActive;
            this.scene = scene;
            this.basis = basis;
        }

        String title() {
            if (!autoSwitch && !glassesActive) return "手动方案：" + scene.label;
            return "当前场景：" + scene.label;
        }

        String detail() { return "依据：" + basis; }
    }

    private SceneStatus() {}

    /** Reads the live device state and resolves the current scene snapshot. */
    static Snapshot current(Context context, RingSession session) {
        GlassesMode glasses = GlassesMode.get(context);
        MediaState media = MediaState.get(context);
        boolean auto = GestureSchemes.autoSwitch(context);
        GestureSchemes.Scene manual = GestureSchemes.currentScene(context);
        String foreground = session != null ? session.foregroundPackage() : null;
        SchemeScope.Match scope = SchemeScope.match(context, foreground);
        MediaState.Kind music = MediaState.Kind.NONE;
        if (ContextRouter.requiresMusicState(glasses, scope, context)) {
            music = media.musicKind(foreground);
        }
        return resolve(glasses.active(), auto, manual, foreground, scope, music, media.hasNotificationAccess());
    }

    /** Pure resolution used by the page and unit tests. */
    static Snapshot resolve(boolean glassesActive, boolean autoSwitch, GestureSchemes.Scene manualScene,
                            String foregroundPackage, SchemeScope.Match scope, MediaState.Kind musicKind,
                            boolean notificationAccess) {
        MediaState.Kind music = musicKind == null ? MediaState.Kind.NONE : musicKind;
        boolean playing = music == MediaState.Kind.PLAYING;
        boolean sessionActive = music != MediaState.Kind.NONE;
        boolean launcher = MediaState.isLauncherPackage(foregroundPackage);
        SchemeScope.Match match = scope == null ? new SchemeScope.Match(false, false, false) : scope;
        GestureSchemes.Scene scene = ContextRouter.route(glassesActive, autoSwitch, manualScene, playing, sessionActive,
                launcher, match.desktop, match.music, match.video);
        return new Snapshot(autoSwitch, glassesActive, scene,
                basis(glassesActive, autoSwitch, foregroundPackage, match, music, sessionActive,
                        launcher, notificationAccess));
    }

    /** Mirrors the priority order of {@link ContextRouter#route} to name the deciding rule. */
    private static String basis(boolean glassesActive, boolean autoSwitch, String foregroundPackage,
                                SchemeScope.Match scope, MediaState.Kind music, boolean sessionActive,
                                boolean launcher, boolean notificationAccess) {
        if (glassesActive) return "眼镜已连接 + XiaoLink 会话就绪";
        if (!autoSwitch) return "自动切换已关闭，使用手动方案";
        if (launcher && !sessionActive) return "系统桌面，无音乐会话";
        if (scope.music) return "前台 App 命中音乐作用域";
        if (scope.video) return "前台 App 命中视频作用域";
        if (scope.desktop && !sessionActive) return "前台 App 命中桌面作用域";
        if (sessionActive) {
            if (foregroundPackage != null && MediaState.isMusicPackage(foregroundPackage)) return "前台 App + 播放状态";
            return music == MediaState.Kind.PLAYING ? "后台音乐正在播放" : "后台音乐会话（已暂停）";
        }
        return notificationAccess ? "前台 App + 播放状态" : "前台 App + 音频状态（未开启通知使用权）";
    }
}