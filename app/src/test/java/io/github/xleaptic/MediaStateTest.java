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

    @Test public void fallbackDoesNotTreatShortVideoAudioAsMusic() {
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(false, "com.ss.android.ugc.aweme"));
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(true, "com.ss.android.ugc.aweme"));
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(true, "com.xingin.xhs"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, "com.miui.home"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, null));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, "com.netease.cloudmusic"));
    }
}