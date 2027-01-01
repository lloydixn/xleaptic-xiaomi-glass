package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SceneStatusTest {
    private static final SchemeScope.Match NONE = new SchemeScope.Match(false, false, false);
    private static final SchemeScope.Match MUSIC_SCOPE = new SchemeScope.Match(false, true, false);
    private static final SchemeScope.Match VIDEO_SCOPE = new SchemeScope.Match(false, false, true);
    private static final SchemeScope.Match DESKTOP_SCOPE = new SchemeScope.Match(true, false, false);

    @Test public void manualSceneWinsEvenWhenGlassesActive() {
        SceneStatus.Snapshot s = SceneStatus.resolve(true, true, false, GestureSchemes.Scene.DESKTOP,
                "com.miui.home", DESKTOP_SCOPE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.DESKTOP, s.scene);
        assertEquals("手动方案：桌面方案", s.title());
        assertTrue(s.detail().contains("自动切换已关闭"));
    }

    @Test public void autoSwitchOffShowsManualScheme() {
        SceneStatus.Snapshot s = SceneStatus.resolve(false, false, false, GestureSchemes.Scene.MUSIC,
                "com.ss.android.ugc.aweme", VIDEO_SCOPE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.MUSIC, s.scene);
        assertEquals("手动方案：日常 · 音乐控制", s.title());
        assertTrue(s.detail().contains("自动切换已关闭"));
    }

    @Test public void glassesScreenOffOrLockedReturnsGlasses() {
        SceneStatus.Snapshot s = SceneStatus.resolve(true, true, true, GestureSchemes.Scene.MUSIC,
                "com.ss.android.ugc.aweme", VIDEO_SCOPE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.GLASSES, s.scene);
        assertEquals("当前场景：小米 AI 眼镜专属触控", s.title());
        assertTrue(s.detail().contains("息屏或锁屏"));
    }

    @Test public void glassesUnlockedRoutingFollowsScopes() {
        // 视频作用域 -> 短视频
        SceneStatus.Snapshot video = SceneStatus.resolve(true, false, true, GestureSchemes.Scene.GLASSES,
                "com.ss.android.ugc.aweme", VIDEO_SCOPE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, video.scene);
        assertTrue(video.detail().contains("视频作用域"));

        // 音乐作用域 -> 保持眼镜方案
        SceneStatus.Snapshot music = SceneStatus.resolve(true, false, true, GestureSchemes.Scene.MUSIC,
                "com.netease.cloudmusic", MUSIC_SCOPE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.GLASSES, music.scene);
        assertTrue(music.detail().contains("保持眼镜方案"));

        // 未命中视频/桌面作用域的其它 App -> 保持眼镜方案
        SceneStatus.Snapshot other = SceneStatus.resolve(true, false, true, GestureSchemes.Scene.MUSIC,
                "com.tencent.mm", NONE, MediaState.Kind.NONE, true);
        assertEquals(GestureSchemes.Scene.GLASSES, other.scene);
        assertTrue(other.detail().contains("保持眼镜方案"));
    }

    @Test public void glassesUnlockedDesktopHonoursMusicSession() {
        SceneStatus.Snapshot playing = SceneStatus.resolve(true, false, true, GestureSchemes.Scene.GLASSES,
                "com.miui.home", DESKTOP_SCOPE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.MUSIC, playing.scene);
        assertTrue(playing.detail().contains("正在播放"));

        SceneStatus.Snapshot paused = SceneStatus.resolve(true, false, true, GestureSchemes.Scene.GLASSES,
                "com.miui.home", DESKTOP_SCOPE, MediaState.Kind.PAUSED, true);
        assertEquals(GestureSchemes.Scene.MUSIC, paused.scene);
        assertTrue(paused.detail().contains("已暂停"));
    }

    @Test public void launcherWithoutMusicSessionIsDesktop() {
        SceneStatus.Snapshot s = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.miui.home", DESKTOP_SCOPE, MediaState.Kind.NONE, true);
        assertEquals(GestureSchemes.Scene.DESKTOP, s.scene);
        assertEquals("当前场景：桌面方案", s.title());
        assertTrue(s.detail().contains("系统桌面"));
    }

    @Test public void pausedMusicSessionKeepsMusicSceneOnLauncher() {
        SceneStatus.Snapshot s = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.miui.home", DESKTOP_SCOPE, MediaState.Kind.PAUSED, true);
        assertEquals(GestureSchemes.Scene.MUSIC, s.scene);
        assertTrue(s.detail().contains("已暂停"));
    }

    @Test public void customScopesSelectMusicVideoOrDesktop() {
        SceneStatus.Snapshot music = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.example.player", MUSIC_SCOPE, MediaState.Kind.NONE, true);
        assertEquals(GestureSchemes.Scene.MUSIC, music.scene);
        assertTrue(music.detail().contains("音乐作用域"));

        SceneStatus.Snapshot video = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.example.feed", VIDEO_SCOPE, MediaState.Kind.NONE, true);
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, video.scene);
        assertTrue(video.detail().contains("视频作用域"));

        SceneStatus.Snapshot desktop = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.example.reader", DESKTOP_SCOPE, MediaState.Kind.NONE, true);
        assertEquals(GestureSchemes.Scene.DESKTOP, desktop.scene);
        assertTrue(desktop.detail().contains("桌面作用域"));
    }

    @Test public void foregroundMusicAppWithPlaybackIsMusic() {
        SceneStatus.Snapshot s = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.netease.cloudmusic", MUSIC_SCOPE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.MUSIC, s.scene);
        assertEquals("依据：前台 App 命中音乐作用域", s.detail());

        SceneStatus.Snapshot unscoped = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.netease.cloudmusic", NONE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.MUSIC, unscoped.scene);
        assertEquals("依据：前台 App + 播放状态", unscoped.detail());
    }

    @Test public void backgroundMusicSessionRoutesToMusic() {
        SceneStatus.Snapshot playing = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.example.other", NONE, MediaState.Kind.PLAYING, true);
        assertEquals(GestureSchemes.Scene.MUSIC, playing.scene);
        assertTrue(playing.detail().contains("后台音乐正在播放"));
    }

    @Test public void unknownForegroundFallsBackToShortVideoAndNamesTheBasis() {
        SceneStatus.Snapshot access = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.example.other", NONE, MediaState.Kind.NONE, true);
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, access.scene);
        assertEquals("依据：前台 App + 播放状态", access.detail());

        SceneStatus.Snapshot noAccess = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.example.other", null, null, false);
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, noAccess.scene);
        assertTrue(noAccess.detail().contains("未开启通知使用权"));
    }

    @Test public void shortVideoForegroundUsesVideoScope() {
        SceneStatus.Snapshot s = SceneStatus.resolve(false, false, true, GestureSchemes.Scene.GLASSES,
                "com.ss.android.ugc.aweme", VIDEO_SCOPE, MediaState.Kind.NONE, true);
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, s.scene);
        assertEquals("当前场景：日常 · 短视频控制", s.title());
    }
}
