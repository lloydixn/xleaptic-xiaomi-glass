package io.github.xleaptic;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ForegroundPackageResolverTest {
    private static ForegroundPackageResolver.WindowCandidate win(boolean app, boolean focused, boolean active, String pkg) {
        return new ForegroundPackageResolver.WindowCandidate(app, focused, active, pkg);
    }

    @Test public void freshPackageAlwaysWins() {
        assertEquals("com.ss.android.ugc.aweme",
                ForegroundPackageResolver.resolve("com.tencent.qqmusic", 1000, 1010,
                        "com.ss.android.ugc.aweme", 2000));
    }

    @Test public void staleMusicPackageNotReturnedWhenQueryFailsLongAfter() {
        assertNull(ForegroundPackageResolver.resolve("com.tencent.qqmusic", 10_000, 310_000, null, 2_000));
        assertNull(ForegroundPackageResolver.resolve("com.tencent.qqmusic", 10_000, 10_000 + 2_001, null, 2_000));
    }

    @Test public void briefQueryFailureWithinGraceStillReturnsCached() {
        assertEquals("com.ss.android.ugc.aweme",
                ForegroundPackageResolver.resolve("com.ss.android.ugc.aweme", 10_000, 11_500, null, 2_000));
        assertNull(ForegroundPackageResolver.resolve("com.tencent.qqmusic", 0, 100_000, null, 2_000));
        assertNull(ForegroundPackageResolver.resolve(null, 0, 100, null, 2_000));
        assertNull(ForegroundPackageResolver.resolve("com.a", 50, 10, null, 2_000));
    }

    @Test public void focusedMusicWindowBeatsBackgroundLauncherWindow() {
        List<ForegroundPackageResolver.WindowCandidate> wins = Arrays.asList(
                win(true, false, false, "com.miui.home"),
                win(true, true, true, "com.tencent.qqmusic"));
        assertEquals("com.tencent.qqmusic", ForegroundPackageResolver.pickWindow(wins, () -> "com.miui.home"));
    }

    @Test public void focusedMusicWindowWithUnreadableNodeUsesActiveRootBeforeLauncherFirst() {
        // 音乐 App 焦点窗口根节点暂不可读（pkg=null），桌面窗口排在 first 位置：
        // 必须先查 getRootInActiveWindow() 的音乐包名，绝不能把 first 的桌面包名当成前台！
        List<ForegroundPackageResolver.WindowCandidate> wins = Arrays.asList(
                win(true, false, false, "com.miui.home"),
                win(true, true, true, null));
        assertEquals("com.tencent.qqmusic", ForegroundPackageResolver.pickWindow(wins, () -> "com.tencent.qqmusic"));
    }

    @Test public void focusedWindowUnreadableAndActiveRootNullReturnsNullNotDesktop() {
        List<ForegroundPackageResolver.WindowCandidate> wins = Arrays.asList(
                win(true, false, false, "com.miui.home"),
                win(true, true, true, null));
        assertNull(ForegroundPackageResolver.pickWindow(wins, () -> null));
        assertNull(ForegroundPackageResolver.pickWindow(wins, () -> ""));

        List<ForegroundPackageResolver.WindowCandidate> activeOnly = Arrays.asList(
                win(true, false, true, null),
                win(true, false, false, "com.miui.home"));
        assertEquals("com.netease.cloudmusic",
                ForegroundPackageResolver.pickWindow(activeOnly, () -> "com.netease.cloudmusic"));
        assertNull(ForegroundPackageResolver.pickWindow(activeOnly, () -> null));
    }

    @Test public void nonApplicationWindowsAreIgnoredAndActiveBeatsFirst() {
        List<ForegroundPackageResolver.WindowCandidate> wins = Arrays.asList(
                win(false, true, true, "com.android.systemui"),
                win(true, false, false, "com.miui.home"),
                win(true, false, true, "com.miui.player"));
        assertEquals("com.miui.player", ForegroundPackageResolver.pickWindow(wins, () -> null));
    }

    @Test public void firstFallbackOnlyWhenNoFocusedOrActiveApplicationWindow() {
        List<ForegroundPackageResolver.WindowCandidate> noFlags = Arrays.asList(
                win(true, false, false, "com.example.reader"),
                win(true, false, false, "com.miui.home"));
        assertEquals("com.example.reader", ForegroundPackageResolver.pickWindow(noFlags, () -> null));

        assertNull(ForegroundPackageResolver.pickWindow(
                Collections.singletonList(win(true, true, false, null)), () -> null));
        assertNull(ForegroundPackageResolver.pickWindow(null, null));
    }
}
