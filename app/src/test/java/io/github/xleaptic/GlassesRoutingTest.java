package io.github.xleaptic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 眼镜与手机场景自动切换规则（R1–R6）及三态录像预过滤的纯逻辑单测（mi 与 other oem 通用）。 */
public class GlassesRoutingTest {

    private static GestureSchemes.Scene route(boolean glassesActive, boolean screenGlasses,
                                              boolean musicPlaying, boolean musicSessionActive,
                                              boolean launcher, boolean desktop, boolean music, boolean video) {
        return ContextRouter.route(glassesActive, screenGlasses, true, GestureSchemes.Scene.MUSIC,
                musicPlaying, musicSessionActive, launcher, desktop, music, video);
    }

    @Test public void manualModeBeatsGlassesScreenState() {
        assertEquals(GestureSchemes.Scene.MUSIC, ContextRouter.route(true, true, false,
                GestureSchemes.Scene.MUSIC, false, false, false, false, false, true));
        assertEquals(GestureSchemes.Scene.DESKTOP, ContextRouter.route(true, true, false,
                GestureSchemes.Scene.DESKTOP, false, false, false, false, false, true));
        // 手动选定眼镜方案且自动切换关闭时保持 GLASSES
        assertEquals(GestureSchemes.Scene.GLASSES, ContextRouter.route(true, false, false,
                GestureSchemes.Scene.GLASSES, false, false, false, false, false, true));
    }

    @Test public void glassesActiveScreenOffOrLockedAlwaysGlasses() {
        // 息屏/锁屏（screenGlasses=true）：即使前台在抖音（video 作用域）、音乐 App（music 作用域）或桌面也回眼镜方案
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, true, false, false, false, false, false, true));
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, true, true, true, false, false, true, false));
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, true, true, true, true, true, false, false));
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, true, false, false, false, false, false, false));
    }

    @Test public void unlockedVideoScopeRoutesToShortVideo() {
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, route(true, false, false, false, false, false, false, true));
        // 视频作用域优先于桌面/音乐作用域同时命中的极端情况
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, route(true, false, true, true, false, true, true, true));
    }

    @Test public void unlockedDesktopHonoursBackgroundMusicSession() {
        // 桌面场景 + 音乐播放中/暂停会话在后台（musicSessionActive=true） -> 音乐方案
        assertEquals(GestureSchemes.Scene.MUSIC, route(true, false, true, true, true, false, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, route(true, false, false, true, false, true, false, false));
        // 桌面场景 + 无音乐会话 -> 桌面方案
        assertEquals(GestureSchemes.Scene.DESKTOP, route(true, false, false, false, true, false, false, false));
        assertEquals(GestureSchemes.Scene.DESKTOP, route(true, false, false, false, false, true, false, false));
    }

    @Test public void unlockedMusicScopeAndOtherAppsStayGlasses() {
        // 眼镜连着且 XiaoLink 后台就绪：打开音乐 App（music 作用域）保持眼镜方案，不切音乐方案
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, false, true, true, false, false, true, false));
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, false, false, false, false, false, true, false));
        // 亮屏解锁后不在音乐/视频/桌面作用域的其它 App（如微信）保持眼镜方案
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, false, true, true, false, false, false, false));
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, false, false, false, false, false, false, false));
        // 注意：不在眼镜激活分支里调用方传入的 screenGlasses 只代表屏幕/锁屏，不包含其它后台判断
    }

    @Test public void musicScopeBeatsDesktopCustomScopeInGlassesMode() {
        // 回归：音乐 App（如网易云，musicScopeMatch=true）即使同时被桌面自定义作用域名单包含（desktopScopeMatch=true），
        // 在眼镜已连接、亮屏解锁时也必须保持 GLASSES，绝不能被桌面分支抢走执行桌面方案的手势动作（如桌面单击=打开抖音）。
        // GLASSES 方案默认 SINGLE_TAP = PLAY，因此在网易云里单击仍是播放/暂停音乐，双击/三击/长按仍是拍照/录像/停录。
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, false, false, false, false, true, true, false));
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, false, true, true, false, true, true, false));
        assertEquals(GestureSchemes.Scene.GLASSES, route(true, false, false, true, false, true, true, false));

        // 未命中音乐作用域的纯桌面自定义作用域 App 仍按原桌面规则（无音乐会话 -> DESKTOP；有音乐会话 -> MUSIC）
        assertEquals(GestureSchemes.Scene.DESKTOP, route(true, false, false, false, false, true, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, route(true, false, false, true, false, true, false, false));

        // 系统桌面（launcher=true）规则不受音乐作用域参数干扰
        assertEquals(GestureSchemes.Scene.DESKTOP, route(true, false, false, false, true, true, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, route(true, false, false, true, true, true, false, false));

        // 非眼镜（glassesActive=false）日常路由保持原有行为：音乐作用域优先于桌面作用域返回 MUSIC
        assertEquals(GestureSchemes.Scene.MUSIC, route(false, false, false, false, false, true, true, false));
    }

    @Test public void glassesInactiveAlwaysUsesDailyRouteIgnoringScreenAndMusicRules() {
        // 眼镜未连接（glassesActive=false）：息屏参数即使为 true 也不进眼镜方案；音乐 App 前台正常切音乐
        assertEquals(GestureSchemes.Scene.MUSIC, route(false, true, false, false, false, false, true, false));
        assertEquals(GestureSchemes.Scene.MUSIC, route(false, true, true, true, false, false, true, false));
        // 抖音在前台 -> 短视频（即使音乐在播，视频作用域优先）
        assertEquals(GestureSchemes.Scene.SHORT_VIDEO, route(false, true, true, true, false, false, false, true));
        // 桌面无音乐 -> 桌面；桌面后台有音乐会话 -> 音乐
        assertEquals(GestureSchemes.Scene.DESKTOP, route(false, false, false, false, true, false, false, false));
        assertEquals(GestureSchemes.Scene.MUSIC, route(false, false, false, true, true, false, false, false));
    }

    @Test public void suppressGlassesActionOnlyBlocksKnownRedundantStates() {
        // recording = TRUE：拦截录像中拍照（photo）、录像中开录（startVideo）；放行停录（stopVideo）
        assertTrue(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_PHOTO, Boolean.TRUE));
        assertTrue(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_RECORD_START, Boolean.TRUE));
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_RECORD_STOP, Boolean.TRUE));

        // recording = FALSE：放行拍照与开录；拦截未录像停录（stopVideo 必被 XiaoLink 忽略）
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_PHOTO, Boolean.FALSE));
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_RECORD_START, Boolean.FALSE));
        assertTrue(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_RECORD_STOP, Boolean.FALSE));

        // recording = null（旧版 XiaoLink 未带字段或心跳超时）：全部放行，绝不影响原功能
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_PHOTO, null));
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_RECORD_START, null));
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.GLASSES_RECORD_STOP, null));

        // 非眼镜动作永不预过滤
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.PLAY, Boolean.TRUE));
        assertFalse(ContextRouter.suppressGlassesAction(GestureActions.Action.SYNC, Boolean.FALSE));
        assertFalse(ContextRouter.suppressGlassesAction(null, Boolean.TRUE));
    }
}
