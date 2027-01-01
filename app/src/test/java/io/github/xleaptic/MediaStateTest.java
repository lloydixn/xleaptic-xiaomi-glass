package io.github.xleaptic;

import android.media.session.PlaybackState;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MediaStateTest {
    @Test public void musicPackagesAreRecognisedAndShortVideoIsNotMusic() {
        assertTrue(MediaState.isMusicPackage("com.netease.cloudmusic"));
        assertTrue(MediaState.isMusicPackage("com.tencent.qqmusic"));
        assertTrue(MediaState.isMusicPackage("com.miui.player"));
        assertTrue(MediaState.isMusicPackage("com.apple.android.music"));
        assertTrue(MediaState.isMusicPackage("com.luna.music"));
        assertFalse(MediaState.isMusicPackage("com.ss.android.ugc.aweme"));
        assertFalse(MediaState.isMusicPackage("com.smile.gifmaker"));
        assertFalse(MediaState.isMusicPackage("tv.danmaku.bili"));
        assertFalse(MediaState.isMusicPackage(null));
    }

    @Test public void classifyOnlyCountsMusicSessions() {
        assertEquals(MediaState.Kind.PLAYING, MediaState.classify(Arrays.asList(
                new MediaState.Session("com.ss.android.ugc.aweme", PlaybackState.STATE_PLAYING),
                new MediaState.Session("com.netease.cloudmusic", PlaybackState.STATE_PLAYING))));
        assertEquals(MediaState.Kind.NONE, MediaState.classify(Collections.singletonList(
                new MediaState.Session("com.ss.android.ugc.aweme", PlaybackState.STATE_PLAYING))));
        assertEquals(MediaState.Kind.PAUSED, MediaState.classify(Collections.singletonList(
                new MediaState.Session("com.spotify.music", PlaybackState.STATE_PAUSED))));
        assertEquals(MediaState.Kind.PLAYING, MediaState.classify(Arrays.asList(
                new MediaState.Session("com.spotify.music", PlaybackState.STATE_PAUSED),
                new MediaState.Session("com.miui.player", PlaybackState.STATE_PLAYING))));
        assertEquals(MediaState.Kind.NONE, MediaState.classify(Collections.emptyList()));
    }

    @Test public void staleSessionsFallBackToAudioOnlyAfterForegroundCheck() {
        // 有通知使用权、会话列表里没有音乐会话但系统音频仍在播放：不能直接判为播放，
        // 先要求补查前台包名，避免把短视频声音当作音乐。
        assertEquals(MediaState.Kind.NONE, MediaState.resolve(true, true, MediaState.Kind.NONE, null));
        assertEquals(MediaState.Kind.NONE, MediaState.resolve(true, true, MediaState.Kind.NONE, "com.ss.android.ugc.aweme"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.resolve(true, true, MediaState.Kind.NONE, "com.netease.cloudmusic"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.resolve(true, true, MediaState.Kind.NONE, "com.miui.home"));
        assertEquals(MediaState.Kind.NONE, MediaState.resolve(true, false, MediaState.Kind.NONE, "com.netease.cloudmusic"));
        // 明确的暂停/播放会话保持原有精确结果。
        assertEquals(MediaState.Kind.PAUSED, MediaState.resolve(true, true, MediaState.Kind.PAUSED, "com.netease.cloudmusic"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.resolve(true, false, MediaState.Kind.PLAYING, null));
        // 没有通知使用权时保持既有 fallback 行为。
        assertEquals(MediaState.Kind.PLAYING, MediaState.resolve(false, true, MediaState.Kind.NONE, null));
        assertEquals(MediaState.Kind.NONE, MediaState.resolve(false, true, MediaState.Kind.PLAYING, "com.ss.android.ugc.aweme"));
    }

    @Test public void shortVideoPackagesCoverCommonFeedAppsAndExcludeMusic() {
        String[] feeds = {
                "com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite", "com.zhiliaoapp.musically",
                "com.smile.gifmaker", "tv.danmaku.bili", "com.bilibili.app.blue", "com.phoenix.read",
                "com.phoenix.read.lite", "com.hongguo.shortplay", "com.tencent.weishi", "com.baidu.haokan",
                "com.instagram.android", "com.facebook.katana", "com.snapchat.android", "com.pinterest", "video.like",
                "com.xingin.xhs", "com.coolapk.market", "com.sina.weibo", "com.baidu.tieba",
                "com.zhihu.android", "com.ss.android.article.news", "com.google.android.youtube"
        };
        for (String pkg : feeds) assertTrue(pkg, MediaState.isShortVideoPackage(pkg));
        assertFalse(MediaState.isShortVideoPackage("com.netease.cloudmusic"));
        assertFalse(MediaState.isShortVideoPackage("com.miui.player"));
        assertFalse(MediaState.isShortVideoPackage("com.apple.android.music"));
        assertFalse(MediaState.isShortVideoPackage("com.google.android.apps.youtube.music"));
    }

    @Test public void sceneRoutingPrefersForegroundAppThenMusicPlayback() {
        // 音乐 App 在前台：即使没有播放也走音乐方案。
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.SHORT_VIDEO, false, "com.netease.cloudmusic"));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.SHORT_VIDEO, false, "com.miui.player"));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.SHORT_VIDEO, false, "com.apple.android.music"));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.SHORT_VIDEO, false, "com.luna.music"));
        // 短视频/信息流在前台：优先于播放中的音乐状态。
        for (String pkg : new String[]{ "com.ss.android.ugc.aweme", "tv.danmaku.bili", "com.phoenix.read",
                "com.xingin.xhs", "com.coolapk.market", "com.sina.weibo", "com.baidu.tieba" }) {
            assertEquals(pkg, GestureSchemes.Scene.SHORT_VIDEO, ContextRouter.routeDaily(true,
                    GestureSchemes.Scene.MUSIC, true, pkg));
        }
        // 系统桌面：没有音乐播放时走桌面方案；后台有音乐播放时让位给音乐方案。
        for (String pkg : new String[]{ "com.miui.home", "com.miui.com", "com.android.launcher3",
                "com.google.android.apps.nexuslauncher", "com.huawei.android.launcher" }) {
            assertEquals(pkg, GestureSchemes.Scene.DESKTOP, ContextRouter.routeDaily(true,
                    GestureSchemes.Scene.MUSIC, false, pkg));
            assertEquals(pkg, GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                    GestureSchemes.Scene.DESKTOP, true, pkg));
            assertTrue(pkg, MediaState.isLauncherPackage(pkg));
        }
        // 作用域匹配结果可注入：桌面自定义作用域只在无音乐播放时生效；音乐 > 视频 > 桌面自定义。
        assertEquals(GestureSchemes.Scene.DESKTOP, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.MUSIC, false, true, false, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.DESKTOP, true, true, false, false, false));
        assertEquals(GestureSchemes.Scene.DESKTOP, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.MUSIC, false, false, true, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.DESKTOP, true, false, true, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.DESKTOP, false, false, true, true, true));
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.DESKTOP, false, false, true, false, true));
        // 暂停的音乐会话仍视为音乐会话：桌面单击暂停后仍保持音乐方案，可再次单击恢复播放；
        // 从抖音回到桌面时后台暂停的音乐会话同样让音乐方案优先。
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.DESKTOP, false, true, true, false, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.DESKTOP, false, true, false, true, false, false));
        assertEquals(GestureSchemes.Scene.DESKTOP, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.MUSIC, false, false, true, false, false, false));
        // 非桌面未知前台（且没有音乐在播）仍回退短视频滑动。
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.MUSIC, false, null));
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.MUSIC, false, "com.example.notes"));
        // 已知音乐/短视频场景可跳过 MediaSession 查询；桌面需要判断音乐是否播放，未知前台和眼镜场景也需要查询。
        assertFalse(ContextRouter.requiresMusicState(false, true, GestureSchemes.Scene.MUSIC, "com.ss.android.ugc.aweme"));
        assertFalse(ContextRouter.requiresMusicState(false, true, GestureSchemes.Scene.MUSIC, "com.netease.cloudmusic"));
        assertTrue(ContextRouter.requiresMusicState(false, true, GestureSchemes.Scene.MUSIC, "com.miui.home"));
        assertTrue(ContextRouter.requiresMusicState(false, true, GestureSchemes.Scene.MUSIC, "com.example.notes"));
        assertTrue(ContextRouter.requiresMusicState(true, true, GestureSchemes.Scene.MUSIC, "com.ss.android.ugc.aweme"));
        assertTrue(ContextRouter.requiresMusicState(false, false, GestureSchemes.Scene.GLASSES, "com.ss.android.ugc.aweme"));
        assertFalse(ContextRouter.requiresMusicState(false, false, GestureSchemes.Scene.MUSIC, "com.example.notes"));

        // 后台音乐播放时未知前台仍走音乐。
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(true,
                GestureSchemes.Scene.SHORT_VIDEO, true, null));
        // 眼镜连接且息屏/锁屏进眼镜方案、亮屏抖音走短视频；手动模式优先。
        assertEquals(GestureSchemes.Scene.GLASSES, ContextRouter.route(true, true, true,
                GestureSchemes.Scene.MUSIC, true, true, false, false, false, true));
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, ContextRouter.route(true, false, true,
                GestureSchemes.Scene.MUSIC, true, true, false, false, false, true));
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.routeDaily(false,
                GestureSchemes.Scene.MUSIC, false, "tv.danmaku.bili"));
    }

    @Test public void transportControlsOnlyUsedWhenControllerAdvertisesAction() {
        long skipNext = PlaybackState.ACTION_SKIP_TO_NEXT;
        long skipPrev = PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        long playPause = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE;
        assertTrue(MediaState.supportsMediaAction(skipNext, PlaybackState.STATE_PAUSED, android.view.KeyEvent.KEYCODE_MEDIA_NEXT));
        assertFalse(MediaState.supportsMediaAction(skipNext, PlaybackState.STATE_PAUSED, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        assertTrue(MediaState.supportsMediaAction(skipPrev, PlaybackState.STATE_PLAYING, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        assertTrue(MediaState.prefersMediaKeySkip("com.apple.android.music"));
        assertFalse(MediaState.prefersMediaKeySkip("com.luna.music"));
        assertFalse(MediaState.prefersMediaKeySkip("com.netease.cloudmusic"));
        assertFalse(MediaState.supportsMediaAction(0, PlaybackState.STATE_PLAYING, android.view.KeyEvent.KEYCODE_MEDIA_NEXT));
        assertTrue(MediaState.supportsMediaAction(playPause, PlaybackState.STATE_PAUSED, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        assertFalse(MediaState.supportsMediaAction(skipNext, PlaybackState.STATE_PLAYING, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
    }

    @Test public void fallbackDoesNotTreatShortVideoAudioAsMusic() {
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(false, "com.ss.android.ugc.aweme"));
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(true, "com.ss.android.ugc.aweme"));
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(true, "com.xingin.xhs"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, "com.miui.home"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, null));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, "com.netease.cloudmusic"));
    }
}