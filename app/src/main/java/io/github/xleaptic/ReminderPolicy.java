package io.github.xleaptic;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * T48 纯 Java 提醒策略（不引用 Android 框架，便于本地 JVM 单测）：
 * 1. 通知去重：按通知实体 sbn.key + 内容指纹双层去重，拦「复制验证码/样式展开」引起的同条通知二次震动，
 *    同时保留「同 key 但内容实质不同的新消息」正常提醒，不误杀新短信。
 * 2. 电话通知识别：电话 App 的「来电/通话中」通知不走消息推送，避免接听停震后又被通话通知触发震动。
 * 3. UTF-8 安全截断：限制单次提醒字节数，控制 0x72 分片数（每片 11 字节），减少串行写耗时。
 * 4. 媒体/抖音通知漏斗（mediaFilterDropReason）：仅 other oem 版在协调器中启用，mi 版不启用。
 */
final class ReminderPolicy {
    private ReminderPolicy() {}

    /** 单条消息提醒最大 UTF-8 字节数（132 = 12 个 11 字节分片，约 44 个汉字；原 128 汉字最多 35 片）。 */
    static final int MESSAGE_MAX_UTF8_BYTES = 132;
    /** 同一 sbn.key 极短连发窗口（ms）：拦截 ROM 对同一条通知的瞬时重复回调。 */
    static final long SAME_KEY_BURST_MS = 4_000L;
    /** 同一 pkg+display 完全相同文本去重窗口（ms）。 */
    static final long CONTENT_DEDUPE_MS = 15_000L;
    /** 去重表项过期清理时间（ms）。 */
    private static final long ENTRY_EXPIRE_MS = 10 * 60_000L;

    private static final String[] CALL_PACKAGES = {
            "com.android.dialer", "com.google.android.dialer", "com.android.phone",
            "com.android.server.telecom", "com.samsung.android.dialer", "com.vivo.dialer"
    };

    private static final String[] MEDIA_KEYWORDS = {
            "正在播放", "后台播放", "悬浮窗", "正在直播"
    };

    private static final class Entry {
        final String display;
        final long lastAt;
        Entry(String display, long lastAt) { this.display = display; this.lastAt = lastAt; }
    }

    /** 无状态外部时钟依赖的去重器：由调用方传入单调时钟（SystemClock.elapsedRealtime()）。 */
    static final class Deduper {
        private final Map<String, Entry> byKey = new HashMap<>();
        private final Map<String, Long> byContent = new HashMap<>();

        boolean shouldRemind(String pkg, String sbnKey, String display, boolean onlyAlertOnce, long nowMs) {
            if (display == null || display.trim().isEmpty()) return false;
            prune(nowMs);

            if (sbnKey != null && !sbnKey.isEmpty()) {
                Entry prev = byKey.get(sbnKey);
                if (prev != null) {
                    long dt = nowMs - prev.lastAt;
                    if (dt >= 0 && dt < SAME_KEY_BURST_MS) return false;
                    if (onlyAlertOnce) return false;
                    if (isContentUpdate(prev.display, display)) return false;
                }
            }

            String ck = (pkg == null ? "" : pkg) + "|" + display;
            Long lastContent = byContent.get(ck);
            if (lastContent != null && nowMs - lastContent < CONTENT_DEDUPE_MS) return false;

            if (sbnKey != null && !sbnKey.isEmpty()) {
                byKey.put(sbnKey, new Entry(display, nowMs));
            }
            byContent.put(ck, nowMs);
            return true;
        }

        private void prune(long nowMs) {
            Iterator<Map.Entry<String, Entry>> it = byKey.entrySet().iterator();
            while (it.hasNext()) {
                if (nowMs - it.next().getValue().lastAt > ENTRY_EXPIRE_MS) it.remove();
            }
            Iterator<Map.Entry<String, Long>> it2 = byContent.entrySet().iterator();
            while (it2.hasNext()) {
                if (nowMs - it2.next().getValue() > ENTRY_EXPIRE_MS) it2.remove();
            }
        }
    }

    /**
     * 判断 newDisplay 是否只是 oldDisplay 的「更新/展开/复制状态变化」而非新消息：
     * - 去空白与状态词后相等；或
     * - 一方包含另一方且较短串长度 >= 4（避免极短回复「1」->「11」被误判）。
     */
    static boolean isContentUpdate(String oldDisplay, String newDisplay) {
        if (oldDisplay == null || newDisplay == null) return false;
        String a = normalize(oldDisplay);
        String b = normalize(newDisplay);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (a.equals(b)) return true;
        String shorter = a.length() <= b.length() ? a : b;
        String longer = a.length() <= b.length() ? b : a;
        return shorter.length() >= 4 && longer.contains(shorter);
    }

    private static String normalize(String s) {
        String r = s.replace("已复制到剪贴板", "")
                .replace("复制成功", "")
                .replace("已复制", "")
                .replaceAll("\\s+", "");
        return r.trim();
    }

    /** 是否为电话/通话服务通知（category == "call" 对应 Notification.CATEGORY_CALL，避免直接依赖 Android 常量）。 */
    static boolean isCallOrDialerNotification(String pkg, String category) {
        if ("call".equals(category)) return true;
        if (pkg == null) return false;
        for (String p : CALL_PACKAGES) if (p.equals(pkg)) return true;
        return false;
    }

    /**
     * 按 UTF-8 字节数安全截断（按 codePoint 步进，不会切断多字节汉字/emoji，不产生乱码）。
     */
    static String truncateForPush(String text, int maxBytes) {
        if (text == null || text.isEmpty() || maxBytes <= 0) return "";
        if (text.getBytes(StandardCharsets.UTF_8).length <= maxBytes) return text;
        StringBuilder sb = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int charCount = Character.charCount(cp);
            int cpBytes = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + cpBytes > maxBytes) break;
            sb.appendCodePoint(cp);
            bytes += cpBytes;
            i += charCount;
        }
        return sb.toString();
    }

    /** 抖音（含极速版）包名判定，仅用于 OEM 版的播放/直播文案过滤。 */
    static boolean isDouyinPackage(String pkg) {
        return pkg != null && (pkg.equals("com.ss.android.ugc.aweme") || pkg.startsWith("com.ss.android.ugc.aweme."));
    }

    /**
     * OEM 版媒体/通知漏斗（对应 t48.md §4.2 L2-L5；L1 包名开关与 L6 去重由协调器外层处理）。
     * 返回非 null 字符串表示命中丢弃的原因码（仅用于脱敏日志），null 表示放行。
     *
     * @param importance NotificationManager importance（IMPORTANCE_NONE=0, MIN=1, LOW=2, DEFAULT=3）；未取到传 -1
     */
    static String mediaFilterDropReason(String pkg, int flags, String category, String template,
                                        boolean hasMediaSession, int importance, String title, String text) {
        // L2：前台服务 / 划不掉 / 组汇总壳
        if ((flags & 0x40) != 0) return "L2_FOREGROUND_SERVICE"; // FLAG_FOREGROUND_SERVICE
        if ((flags & 0x20) != 0) return "L2_NO_CLEAR";            // FLAG_NO_CLEAR
        if ((flags & 0x200) != 0) return "L2_GROUP_SUMMARY";      // FLAG_GROUP_SUMMARY

        // L3：非消息分类 / 媒体样式 / MediaSession
        if (category != null) {
            if ("transport".equals(category)) return "L3_TRANSPORT";
            if ("service".equals(category)) return "L3_SERVICE";
            if ("progress".equals(category)) return "L3_PROGRESS";
            if ("status".equals(category)) return "L3_STATUS";
            if ("sys".equals(category)) return "L3_SYSTEM";
        }
        if (hasMediaSession || (template != null && template.endsWith("MediaStyle"))) return "L3_MEDIA_STYLE";

        // L4：静默重要性（0 NONE / 1 MIN / 2 LOW）
        if (importance >= 0 && importance <= 2) return "L4_IMPORTANCE_LOW";

        // L5：抖音非私信通知的播放/直播特征文案（私信 category="msg" 或白名单 IM 不启用，防误杀聊天内容）
        if (isDouyinPackage(pkg) && !"msg".equals(category)) {
            String all = (title == null ? "" : title) + " " + (text == null ? "" : text);
            for (String kw : MEDIA_KEYWORDS) {
                if (all.contains(kw)) return "L5_DOUYIN_MEDIA_TEXT";
            }
        }
        return null;
    }
}
