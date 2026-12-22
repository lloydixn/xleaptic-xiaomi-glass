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

    @Test public void fallbackDoesNotTreatShortVideoAudioAsMusic() {
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(false, "com.ss.android.ugc.aweme"));
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(true, "com.ss.android.ugc.aweme"));
        assertEquals(MediaState.Kind.NONE, MediaState.fallback(true, "com.xingin.xhs"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, "com.miui.home"));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, null));
        assertEquals(MediaState.Kind.PLAYING, MediaState.fallback(true, "com.netease.cloudmusic"));
    }
}