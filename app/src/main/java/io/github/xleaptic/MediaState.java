package io.github.xleaptic;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 读取系统媒体会话，判断「后台是否有音乐在播放」。
 * 有通知使用权时使用 MediaSessionManager（精确）；没有时降级为 AudioManager.isMusicActive()
 * 并结合无障碍服务提供的前台包名，避免把短视频声音当成音乐。
 */
final class MediaState {
    private static final Set<String> MUSIC_PACKAGES = new HashSet<>(Arrays.asList(
            "com.miui.player", "com.tencent.qqmusic", "com.netease.cloudmusic", "com.kugou.android",
            "com.kugou.android.lite", "com.luna.music", "com.ximalaya.ting.android", "com.apple.android.music",
            "com.spotify.music", "com.google.android.apps.youtube.music", "com.amazon.music",
            "com.samsung.android.music", "com.sec.android.app.music", "com.android.music", "com.oppo.music",
            "com.vivo.music", "com.huawei.music", "com.coloros.music", "com.soundcloud.android",
            "com.deezer.android.app", "com.pandora.android", "com.aspiro.tidal"
    ));
    private static final String[] MUSIC_HINTS = { "music", "player", "podcast", "radio", "audiobook" };
    private static final String[] NOT_MUSIC_HINTS = {
            "video", "aweme", "douyin", "kuaishou", "bilibili", "short", "tiktok", "reels"
    };
    private static final String[] FEED_HINTS = {
            "aweme", "douyin", "kuaishou", "bilibili", "xiaohongshu", "xingin", "weibo",
            "tiktok", "reels", "shortvideo", "kuaikan", "zhihu", "toutiao", "youtube"
    };
    private static MediaState instance;

    private final Context context;
    private final AudioManager audio;
    private final MediaSessionManager sessions;
    private final ComponentName listener;

    private MediaState(Context context) {
        this.context = context.getApplicationContext();
        audio = this.context.getSystemService(AudioManager.class);
        sessions = this.context.getSystemService(MediaSessionManager.class);
        listener = new ComponentName(this.context, MediaListenerService.class);
    }

    static synchronized MediaState get(Context context) {
        if (instance == null) instance = new MediaState(context);
        return instance;
    }

    /** 媒体会话的包名与播放状态（从 Android 框架对象抽取出来，便于单测）。 */
    static final class Session {
        final String pkg;
        final int state;

        Session(String pkg, int state) {
            this.pkg = pkg;
            this.state = state;
        }
    }

    enum Kind { PLAYING, PAUSED, NONE }

    static boolean isMusicPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (MUSIC_PACKAGES.contains(p)) return true;
        for (String hint : NOT_MUSIC_HINTS) if (p.contains(hint)) return false;
        for (String hint : MUSIC_HINTS) if (p.contains(hint)) return true;
        return false;
    }

    /** 只把音乐类 App 的会话算作音乐；短视频/信息流的音频不算。 */
    static Kind classify(List<Session> list) {
        boolean paused = false;
        if (list != null) {
            for (Session s : list) {
                if (s == null || !isMusicPackage(s.pkg)) continue;
                if (s.state == PlaybackState.STATE_PLAYING) return Kind.PLAYING;
                if (s.state == PlaybackState.STATE_PAUSED || s.state == PlaybackState.STATE_BUFFERING
                        || s.state == PlaybackState.STATE_CONNECTING) paused = true;
            }
        }
        return paused ? Kind.PAUSED : Kind.NONE;
    }

    /** 没有通知使用权时的近似：只有前台是短视频/信息流类 App 时，才把声音视为非音乐。 */
    static Kind fallback(boolean audioActive, String foregroundPackage) {
        if (!audioActive) return Kind.NONE;
        if (foregroundPackage != null && !isMusicPackage(foregroundPackage) && isFeedPackage(foregroundPackage)) {
            return Kind.NONE;
        }
        return Kind.PLAYING;
    }

    static boolean isFeedPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        for (String hint : FEED_HINTS) if (p.contains(hint)) return true;
        return false;
    }

    /** 短视频/信息流场景判定（用于日常手势自动切换）。 */
    static boolean isShortVideoPackage(String pkg) {
        return isFeedPackage(pkg);
    }

    boolean hasNotificationAccess() {
        try {
            if (Build.VERSION.SDK_INT >= 27) {
                NotificationManager nm = context.getSystemService(NotificationManager.class);
                if (nm != null) return nm.isNotificationListenerAccessGranted(listener);
            }
        } catch (RuntimeException ignored) {}
        String enabled = Settings.Secure.getString(context.getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(enabled)) return false;
        for (String name : enabled.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(name);
            if (listener.equals(cn)) return true;
        }
        return false;
    }

    private List<Session> activeSessions() {
        if (sessions == null) return null;
        try {
            List<MediaController> controllers = sessions.getActiveSessions(listener);
            List<Session> list = new ArrayList<>();
            for (MediaController controller : controllers) {
                PlaybackState state = controller.getPlaybackState();
                int code = state == null ? PlaybackState.STATE_NONE : state.getState();
                list.add(new Session(controller.getPackageName(), code));
            }
            return list;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 有通知使用权但媒体会话缺失/过期时的判定；foregroundPackage 为空表示需要调用方再补查一次。 */
    static Kind resolve(boolean notificationAccess, boolean audioActive, Kind sessionKind, String foregroundPackage) {
        if (!notificationAccess) return fallback(audioActive, foregroundPackage);
        if (sessionKind == Kind.PLAYING || sessionKind == Kind.PAUSED) return sessionKind;
        if (!audioActive) return Kind.NONE;
        if (foregroundPackage == null) return Kind.NONE;
        return isFeedPackage(foregroundPackage) ? Kind.NONE : Kind.PLAYING;
    }

    boolean audioActive() {
        return audio != null && audio.isMusicActive();
    }

    Kind musicKind(String foregroundPackage) {
        boolean audioActive = audioActive();
        if (hasNotificationAccess()) {
            List<Session> list = activeSessions();
            if (list != null) return resolve(true, audioActive, classify(list), foregroundPackage);
        }
        return fallback(audioActive, foregroundPackage);
    }

    boolean musicPlaying(String foregroundPackage) {
        return musicKind(foregroundPackage) == Kind.PLAYING;
    }
}