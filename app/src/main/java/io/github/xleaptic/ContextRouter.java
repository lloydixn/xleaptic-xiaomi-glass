package io.github.xleaptic;

import android.content.Context;
import android.content.Intent;

import io.github.xleaptic.protocol.Gesture;

/**
 * 手势场景路由器：根据当前状态选择三个独立场景之一。
 *   GLASSES     眼镜 ACL 已连接且 XiaoLink 会话心跳就绪
 *   SHORT_VIDEO 自动切换开启且前台是短视频/信息流 App
 *   MUSIC       音乐播放中 / 音乐 App 在前台，或日常回退
 * 只做场景选择与手势广播，不改变戒指原始触控模式或系统触控。
 */
final class ContextRouter {
    private ContextRouter() {}

    static GestureSchemes.Scene scene(GlassesMode glasses, boolean musicPlaying,
                                      String foregroundPackage, Context context) {
        if (glasses != null && glasses.active()) return GestureSchemes.Scene.GLASSES;
        if (!GestureSchemes.autoSwitch(context)) return GestureSchemes.currentScene(context);
        if (MediaState.isShortVideoPackage(foregroundPackage)) return GestureSchemes.Scene.SHORT_VIDEO;
        if (musicPlaying || MediaState.isMusicPackage(foregroundPackage)) return GestureSchemes.Scene.MUSIC;
        return GestureSchemes.Scene.MUSIC;
    }

    static void broadcast(Context context, Gesture gesture) {
        if (gesture == null) return;
        context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                .setPackage(GlassesMode.XIAOLINK_PACKAGE)
                .putExtra("gesture", gesture.name()));
    }
}