package io.github.xleaptic;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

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
            "com.deezer.android.app", "com.pandora.android", "com.aspiro.tidal",
            "cn.kuwo.player", "com.migu.music", "com.tencent.qqmusiclite"
    ));
    private static final String[] MUSIC_HINTS = { "music", "player", "podcast", "radio", "audiobook" };
    private static final String[] NOT_MUSIC_HINTS = {
            "video", "aweme", "douyin", "kuaishou", "bilibili", "short", "tiktok", "reels",
            "musically", "trill", "pilipili", "coolapk", "tieba", "weibo", "zhihu", "phoenix"
    };
    private static final String[] FEED_HINTS = {
            "aweme", "douyin", "kuaishou", "bilibili", "xiaohongshu", "xingin", "weibo",
            "tiktok", "reels", "shortvideo", "kuaikan", "zhihu", "toutiao", "youtube"
    };
    /** 短视频/短剧/信息流/视频 App（含国内、Google Play 国际版及主要变体）；只存包名字符串，不增加图标或资源，包体开销约 1–2KB。 */
    private static final Set<String> SHORT_VIDEO_PACKAGES = new HashSet<>(Arrays.asList(
            // 抖音系 / TikTok
            "com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite", "com.ss.android.ugc.aweme.hd",
            "com.ss.android.ugc.live", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically",
            "com.zhiliaoapp.musically.go", "com.zhiliaoapp.musically.lite",
            // 快手 / 快手极速版
            "com.smile.gifmaker", "com.kuaishou.nebula",
            // Bilibili 系列 / 概念版 / 国际版 / 第三方
            "tv.danmaku.bili", "tv.danmaku.bilibilihd", "com.bilibili.app.in", "com.bilibili.app.blue",
            "com.bilibili.app.bili", "com.bilibili.app.bilibili", "com.pilipili.app", "com.pilipili",
            "com.xiaoma.pilipili", "com.pilipili.pilipili",
            // 红果短剧及短剧变体
            "com.phoenix.read", "com.phoenix.read.lite", "com.phoenix.read.hd",
            "com.hongguo.shortplay", "com.hongguo.read", "com.hongguoduanju",
            // 小红书 / 酷安 / 微博 / 贴吧 / 知乎 / 头条 / 西瓜
            "com.xingin.xhs", "com.xingin.xhs.lite", "com.coolapk.market", "com.coolapk.market.lite",
            "com.sina.weibo", "com.weico.international", "com.baidu.tieba", "com.baidu.tieba.mini",
            "com.zhihu.android", "com.zhihu.android.lite", "com.ss.android.article.news",
            "com.ss.android.article.lite", "com.ss.android.article.video",
            // 微视 / 好看视频 / 皮皮虾 / 最右 / 美拍 / 快看
            "com.tencent.weishi", "com.baidu.haokan", "com.sup.android.superb",
            "cn.xiaochuankeji.tieba", "com.meitu.meipaimv", "com.kuaikan.comic", "com.kuaikan.comic.lite",
            // 长视频平台的短视频 / 信息流入口
            "com.tencent.qqlive", "com.qiyi.video", "com.youku.phone", "com.hunantv.imgo.activity",
            "com.tencent.news", "com.netease.newsreader.activity", "com.ifeng.news2",
            // Google Play 海外版 / 国际版短视频与视频信息流
            "com.google.android.youtube", "com.google.android.youtube.tv",
            "com.google.android.apps.youtube.mango", "com.google.android.apps.youtube.kids",
            "com.instagram.android", "com.instagram.lite", "com.facebook.katana", "com.facebook.lite",
            "com.snapchat.android", "com.twitter.android", "com.reddit.frontpage", "com.pinterest",
            "com.kwai.video", "com.kwai.video.lite", "com.kwai.kuaishou.video.lite",
            "video.like", "sg.bigo.live", "co.triller.droid", "com.clapper.app",
            "com.vimeo.android.videoapp", "com.dailymotion.dailymotion", "com.rumble.battles"
    ));
    private static final String[] SHORT_VIDEO_HINTS = {
            "aweme", "douyin", "tiktok", "trill", "musically", "kuaishou", "gifmaker", "kwai",
            "bilibili", "bili", "pilipili", "xiaohongshu", "xingin", "coolapk", "weibo", "tieba",
            "zhihu", "toutiao", "article.news", "article.video", "xigua", "phoenix", "hongguo",
            "duanju", "shortplay", "shortdrama", "kuaikan", "weishi", "haokan", "pipixia", "superb",
            "meipai", "youtube", "reels", "shortvideo", "instagram", "facebook", "snapchat",
            "twitter", "reddit", "pinterest", "likee", "bigo", "vimeo", "dailymotion", "rumble"
    };
    private static MediaState instance;

    private final Context context;
    private final AudioManager audio;
    private final MediaSessionManager sessions;
    private final ComponentName listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private String lastSignature = "";
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (listeners.isEmpty()) return;
            String signature = snapshotSignature();
            if (!signature.equals(lastSignature)) {
                lastSignature = signature;
                notifyListeners();
            }
            main.postDelayed(this, 1000L);
        }
    };

    /** Lightweight change listener for pages (polled once per second only while someone listens). */
    void addListener(Runnable listener) {
        if (listener == null || listeners.contains(listener)) return;
        listeners.add(listener);
        main.removeCallbacks(poll);
        lastSignature = snapshotSignature();
        main.postDelayed(poll, 1000L);
    }

    void removeListener(Runnable listener) {
        if (listener == null) return;
        listeners.remove(listener);
        if (listeners.isEmpty()) main.removeCallbacks(poll);
    }

    private String snapshotSignature() {
        StringBuilder builder = new StringBuilder();
        boolean access = hasNotificationAccess();
        builder.append(audioActive()).append('|').append(access).append('|');
        if (access) {
            List<Session> list = activeSessions();
            if (list != null) {
                for (Session session : list) builder.append(session.pkg).append(':').append(session.state).append(',');
            }
        }
        return builder.toString();
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException ignored) {}
        }
    }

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
        if (foregroundPackage != null && !isMusicPackage(foregroundPackage) && isShortVideoPackage(foregroundPackage)) {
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

    /** 系统桌面/Launcher 包名：用于桌面时自动走音乐方案，避免误触发短视频滑动/点赞。 */
    static boolean isLauncherPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (p.equals("com.miui.com") || p.equals("com.miui.home") || p.startsWith("com.miui.home.")) return true;
        return p.endsWith(".home") || p.contains("launcher");
    }

    /** 短视频/信息流场景判定（用于日常手势自动切换）；音乐 App 永远优先按音乐处理。 */
    static boolean isShortVideoPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        if (isMusicPackage(p)) return false;
        if (SHORT_VIDEO_PACKAGES.contains(p)) return true;
        for (String hint : SHORT_VIDEO_HINTS) if (p.contains(hint)) return true;
        return false;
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

    private List<MediaController> activeControllers() {
        if (sessions == null) return null;
        try {
            return sessions.getActiveSessions(listener);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private List<Session> activeSessions() {
        List<MediaController> controllers = activeControllers();
        if (controllers == null) return null;
        List<Session> list = new ArrayList<>();
        for (MediaController controller : controllers) {
            PlaybackState state = controller.getPlaybackState();
            int code = state == null ? PlaybackState.STATE_NONE : state.getState();
            list.add(new Session(controller.getPackageName(), code));
        }
        return list;
    }

    /**
     * 直接通过 MediaController 的 TransportControls 控制音乐。
     * 选择优先级：前台音乐 App > 后台正在播放的音乐 > 最近通过手势打开的音乐 App。
     * 只有控制器 PlaybackState 明确声明支持对应动作时才使用 TransportControls；
     * 不支持时返回 false，让调用方回退到系统媒体键（兼容 Apple Music、汽水音乐等自定义播放器）。
     */
    boolean controlMedia(int keyCode, String foregroundPackage, String preferredPackage) {
        List<MediaController> controllers = activeControllers();
        if (controllers == null || controllers.isEmpty()) return false;
        String foregroundMusic = foregroundPackage != null && isMusicPackage(foregroundPackage)
                ? foregroundPackage : null;
        MediaController best = null;
        int bestScore = -1;
        for (MediaController controller : controllers) {
            String pkg = controller.getPackageName();
            if (!isMusicPackage(pkg)) continue;
            PlaybackState state = controller.getPlaybackState();
            int score = 0;
            if (foregroundMusic != null && foregroundMusic.equalsIgnoreCase(pkg)) score += 12;
            if (preferredPackage != null && preferredPackage.equalsIgnoreCase(pkg)) score += 4;
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) score += 6;
            // 支持目标动作的控制器优先；即使某控制器不支持动作，也先按前台/播放状态选主控制器，再决定回退。
            if (state != null && supportsMediaAction(state, keyCode)) score += 2;
            if (score > bestScore) {
                bestScore = score;
                best = controller;
            }
        }
        if (best == null || best.getTransportControls() == null) return false;
        PlaybackState chosenState = best.getPlaybackState();
        if (!supportsMediaAction(chosenState, keyCode)) {
            Log.i("Xleaptic", "media transport unsupported pkg=" + best.getPackageName()
                    + " key=" + keyCode + " actions=" + (chosenState == null ? 0 : chosenState.getActions()));
            return false;
        }
        try {
            Log.i("Xleaptic", "media transport pkg=" + best.getPackageName() + " key=" + keyCode
                    + " actions=" + chosenState.getActions() + " state=" + chosenState.getState());
            MediaController.TransportControls controls = best.getTransportControls();
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                PlaybackState state = best.getPlaybackState();
                boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
                if (playing) controls.pause();
                else controls.play();
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                controls.skipToNext();
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                controls.skipToPrevious();
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
                controls.play();
            } else if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                controls.pause();
            } else {
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Apple Music Android 的 MediaController 可能声明支持 skip 但 TransportControls 实际无效，切歌优先走系统媒体键。 */
    static boolean prefersMediaKeySkip(String pkg) {
        return pkg != null && "com.apple.android.music".equalsIgnoreCase(pkg);
    }

    private static boolean supportsMediaAction(PlaybackState state, int keyCode) {
        if (state == null) return false;
        return supportsMediaAction(state.getActions(), state.getState(), keyCode);
    }

    /** 判断控制器声明的 PlaybackState actions 是否支持目标媒体键；不支持时回退系统媒体键。 */
    static boolean supportsMediaAction(long actions, int stateCode, int keyCode) {
        if (actions == 0) return false;
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            return (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            return (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            boolean playing = stateCode == PlaybackState.STATE_PLAYING;
            return (actions & PlaybackState.ACTION_PLAY_PAUSE) != 0
                    || (actions & (playing ? PlaybackState.ACTION_PAUSE : PlaybackState.ACTION_PLAY)) != 0;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
            return (actions & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) != 0;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            return (actions & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) != 0;
        }
        return false;
    }

    /** 有通知使用权但媒体会话缺失/过期时的判定；foregroundPackage 为空表示需要调用方再补查一次。 */
    static Kind resolve(boolean notificationAccess, boolean audioActive, Kind sessionKind, String foregroundPackage) {
        if (!notificationAccess) return fallback(audioActive, foregroundPackage);
        if (sessionKind == Kind.PLAYING || sessionKind == Kind.PAUSED) return sessionKind;
        if (!audioActive) return Kind.NONE;
        if (foregroundPackage == null) return Kind.NONE;
        return isShortVideoPackage(foregroundPackage) ? Kind.NONE : Kind.PLAYING;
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