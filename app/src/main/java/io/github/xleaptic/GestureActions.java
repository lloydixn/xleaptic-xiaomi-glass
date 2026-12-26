package io.github.xleaptic;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.widget.Toast;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;

final class GestureActions {
    enum Action {
        NONE("不执行动作"),
        PLAY("播放 / 暂停"), NEXT("下一首"), PREVIOUS("上一首"),
        LOUDER("增大媒体音量"), QUIETER("减小媒体音量"),
        SOUND("让手机响一声"), VIBRATE_RING("让戒指震动"), SYNC("同步今天"),
        LAUNCH("打开指定应用"), BROADCAST("通知自动化应用"), SHUTTER("相机快门"),
        TAP("点按屏幕"), SWIPE_UP("向上滑屏"), SWIPE_DOWN("向下滑屏"),
        SWIPE_LEFT("向左滑屏"), SWIPE_RIGHT("向右滑屏"),
        LIKE("点赞"), NEXT_VIDEO("下一个视频"), PREV_VIDEO("上一个视频"),
        GLASSES_PHOTO("眼镜拍照"), GLASSES_RECORD_START("眼镜开始录像"),
        GLASSES_RECORD_STOP("眼镜结束录像"),
        AUTO_SWIPE_UP("播放时上一首 / 否则上滑屏幕"),
        AUTO_SWIPE_DOWN("播放时下一首 / 否则下滑屏幕");

        final String label;
        Action(String label) { this.label = label; }
    }

    private GestureActions() {}

    private static final long RECENT_LAUNCH_MS = 15_000L;
    private static final long[] RETRY_DELAYS_MS = { 350L, 750L, 1400L };
    private static String recentMusicPackage;
    private static long recentMusicAt;

    private static void noteMusicLaunch(Context context, String pkg, RingControlService service) {
        if (pkg != null && MediaState.isMusicPackage(pkg)) {
            recentMusicPackage = pkg;
            recentMusicAt = SystemClock.elapsedRealtime();
        }
        if (service != null && pkg != null) service.noteLaunchedPackage(pkg);
    }

    /** 打开/切换到音乐 App 的瞬间开始 15 秒会话预热窗口，期间媒体控制器未就绪会自动重试。 */
    static void noteForegroundPackage(String pkg) {
        if (pkg != null && MediaState.isMusicPackage(pkg)) {
            long now = SystemClock.elapsedRealtime();
            if (!pkg.equals(recentMusicPackage) || now - recentMusicAt >= RECENT_LAUNCH_MS) {
                recentMusicPackage = pkg;
                recentMusicAt = now;
            }
        }
    }

    private static String preferredMusicPackage(String foregroundPackage) {
        if (foregroundPackage != null && MediaState.isMusicPackage(foregroundPackage)) return foregroundPackage;
        if (recentMusicPackage != null && SystemClock.elapsedRealtime() - recentMusicAt < RECENT_LAUNCH_MS) {
            return recentMusicPackage;
        }
        return foregroundPackage;
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("gesture_actions", Context.MODE_PRIVATE);
    }

    static boolean enabled(SharedPreferences prefs, String address) {
        return prefs.getBoolean(address + ".enabled", false);
    }

    private static void toast(Context context, String text) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
    }

    static void runSelected(Context context, RingClient ring, boolean ready, RingControlService service,
                            Activity foreground, String address, Gesture gesture,
                            GestureSchemes.Scene scene, Action selected, boolean musicPlaying,
                            String foregroundPackage) {
        if (selected == null) return;
        String arg = GestureSchemes.argument(context, scene, gesture);
        int x = GestureSchemes.coordinate(context, scene, gesture, "x", 50);
        int y = GestureSchemes.coordinate(context, scene, gesture, "y", 50);
        try {
            switch (selected) {
                case NONE: break;
                case PLAY: media(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, foregroundPackage); break;
                case NEXT: media(context, KeyEvent.KEYCODE_MEDIA_NEXT, foregroundPackage); break;
                case PREVIOUS: media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS, foregroundPackage); break;
                case LOUDER: case QUIETER: {
                    AudioManager audio = context.getSystemService(AudioManager.class);
                    if (audio != null) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            selected == Action.LOUDER ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                            AudioManager.FLAG_SHOW_UI);
                    break;
                }
                case SOUND: sound(context); break;
                case VIBRATE_RING: case SYNC:
                    if (!ready) toast(context, "戒指正忙，请稍后再试");
                    else if (ring != null) {
                        if (selected == Action.SYNC) ring.sync(1);
                        else ring.findRing();
                    }
                    break;
                case LAUNCH: {
                    boolean canLaunchFromUi = foreground != null && foreground.hasWindowFocus();
                    if (!canLaunchFromUi && service == null) {
                        toast(context, "请返回 " + context.getString(R.string.app_name)
                                + " 或开启 " + context.getString(R.string.ring_control_label));
                        break;
                    }
                    Intent launch = arg == null ? null : context.getPackageManager().getLaunchIntentForPackage(arg);
                    if (launch == null) toast(context, "找不到所选应用");
                    else if (canLaunchFromUi) {
                        foreground.startActivity(launch);
                        noteMusicLaunch(context, arg, service);
                    } else {
                        service.openApp(launch);
                        noteMusicLaunch(context, arg, service);
                    }
                    break;
                }
                case BROADCAST:
                    if (arg != null) context.sendBroadcast(new Intent("io.github.xleaptic.action.RING_GESTURE")
                            .setPackage(arg).putExtra("gesture", gesture.name()));
                    break;
                case GLASSES_PHOTO:
                    ContextRouter.broadcast(context, Gesture.DOUBLE_TAP);
                    break;
                case GLASSES_RECORD_START:
                    ContextRouter.broadcast(context, Gesture.TRIPLE_TAP);
                    break;
                case GLASSES_RECORD_STOP:
                    ContextRouter.broadcast(context, Gesture.LONG_PRESS);
                    break;
                case AUTO_SWIPE_UP:
                    if (musicPlaying) media(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS, foregroundPackage);
                    else swipeOrMedia(context, service, true, foregroundPackage);
                    break;
                case AUTO_SWIPE_DOWN:
                    if (musicPlaying) media(context, KeyEvent.KEYCODE_MEDIA_NEXT, foregroundPackage);
                    else swipeOrMedia(context, service, false, foregroundPackage);
                    break;
                case NEXT_VIDEO:
                    swipeOrMedia(context, service, true, foregroundPackage);
                    break;
                case PREV_VIDEO:
                    swipeOrMedia(context, service, false, foregroundPackage);
                    break;
                case LIKE:
                    if (service != null && service.doubleTapCenter()) break;
                    if (foreground != null) toast(context, "请先开启 " + context.getString(R.string.ring_control_label) + " 后再双击点赞");
                    break;
                case SHUTTER: case TAP: case SWIPE_UP: case SWIPE_DOWN: case SWIPE_LEFT: case SWIPE_RIGHT:
                    if (service != null) service.touch(selected, arg, x, y);
                    else if (foreground != null) toast(context,
                            "请先在系统设置中开启 " + context.getString(R.string.ring_control_label));
                    break;
            }
        } catch (RuntimeException e) {
            toast(context, "手势动作失败 · " + e.getMessage());
        }
    }

    private static void swipeOrMedia(Context context, RingControlService service, boolean up, String foregroundPackage) {
        if (service != null && service.isUnlocked() && service.swipeScreen(up)) return;
        media(context, up ? KeyEvent.KEYCODE_MEDIA_PREVIOUS : KeyEvent.KEYCODE_MEDIA_NEXT, foregroundPackage);
    }

    /**
     * 优先直接控制前台/最近打开的音乐 App 的 MediaController；
     * 若音乐 App 刚冷启动、MediaSession 还没注册，短暂重试几次再把命令落入系统媒体键。
     */
    static void media(Context context, int key, String foregroundPackage) {
        String preferred = preferredMusicPackage(foregroundPackage);
        boolean skipKey = key == KeyEvent.KEYCODE_MEDIA_NEXT || key == KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        String target = foregroundPackage != null && MediaState.isMusicPackage(foregroundPackage)
                ? foregroundPackage : preferred;
        if (skipKey && MediaState.prefersMediaKeySkip(target)) {
            android.util.Log.i("Xleaptic", "media key skip pkg=" + target + " key=" + key);
            dispatchMediaKey(context, key);
            return;
        }
        if (MediaState.get(context).controlMedia(key, foregroundPackage, preferred)) return;
        boolean recentMusicLaunch = preferred != null && MediaState.isMusicPackage(preferred)
                && recentMusicPackage != null && preferred.equals(recentMusicPackage)
                && SystemClock.elapsedRealtime() - recentMusicAt < RECENT_LAUNCH_MS;
        if (recentMusicLaunch) {
            retryMusicControl(context.getApplicationContext(), key, foregroundPackage, preferred, 0);
            return;
        }
        dispatchMediaKey(context, key);
    }

    private static void retryMusicControl(Context context, int key, String foregroundPackage,
                                          String preferred, int attempt) {
        if (attempt >= RETRY_DELAYS_MS.length) {
            dispatchMediaKey(context, key);
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (MediaState.get(context).controlMedia(key, foregroundPackage, preferred)) return;
            retryMusicControl(context, key, foregroundPackage, preferred, attempt + 1);
        }, RETRY_DELAYS_MS[attempt]);
    }

    private static void dispatchMediaKey(Context context, int key) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio == null) return;
        long now = SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0, KeyEvent.FLAG_FROM_SYSTEM));
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0, KeyEvent.FLAG_FROM_SYSTEM));
    }

    /** 让手机响一声。 */
    static void sound(Context context) {
        ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
        tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 600);
        new Handler(Looper.getMainLooper()).postDelayed(tone::release, 700);
    }
}