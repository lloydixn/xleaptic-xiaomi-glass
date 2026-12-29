package io.github.xleaptic.protocol;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Mirrors original {@code RingBleMessagingAppKind}: pushMsg type byte, package filter,
 * and which single SetANCSReq bit {@code buildAncsReq} sets from a zero base.
 */
public enum MessagingAppKind {
    CALL("call", "来电", (byte) 0, false, 0, 0, packages()),
    SMS("sms", "短信", (byte) 1, true, 0, 1, packages(
            "com.android.mms", "com.google.android.apps.messaging", "com.samsung.android.messaging")),
    QQ("qq", "QQ", (byte) 2, true, 0, 2, packages("com.tencent.mobileqq")),
    WECHAT("wechat", "微信", (byte) 3, true, 0, 3, packages("com.tencent.mm")),
    FACEBOOK("facebook", "Facebook", (byte) 5, true, 0, 4, packages("com.facebook.katana", "com.facebook.orca")),
    WHATSAPP("whatsapp", "WhatsApp", (byte) 6, true, 0, 5, packages("com.whatsapp")),
    TWITTER("twitter", "X", (byte) 7, true, 0, 6, packages("com.twitter.android")),
    LINE("line", "Line", (byte) 9, true, 1, 0, packages("jp.naver.line.android")),
    LINKEDIN("linkedin", "LinkedIn", (byte) 8, true, 1, 1, packages("com.linkedin.android")),
    INSTAGRAM("instagram", "Instagram", (byte) 8, true, 1, 2, packages("com.instagram.android")),
    TIM("tim", "TIM", (byte) 2, true, 1, 3, packages("com.tencent.tim")),
    SNAPCHAT("snapchat", "Snapchat", (byte) 8, true, 1, 4, packages("com.snapchat.android")),
    OTHER("other", "其他", (byte) 8, true, 1, 7, packages());

    public final String hostKey;
    public final String displayName;
    public final byte pushMsgType;
    public final boolean listensToSystemNotification;
    /** 0 = SetANCSReq.b (first payload byte), 1 = SetANCSReq.c (second). */
    public final int ancsByteIndex;
    public final int ancsBit;
    public final Set<String> packageNames;

    MessagingAppKind(String hostKey, String displayName, byte pushMsgType, boolean listens,
                     int ancsByteIndex, int ancsBit, Set<String> packageNames) {
        this.hostKey = hostKey;
        this.displayName = displayName;
        this.pushMsgType = pushMsgType;
        this.listensToSystemNotification = listens;
        this.ancsByteIndex = ancsByteIndex;
        this.ancsBit = ancsBit;
        this.packageNames = packageNames;
    }

    public static MessagingAppKind forPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()) return null;
        for (MessagingAppKind kind : values()) {
            if (!kind.listensToSystemNotification) continue;
            if (kind == OTHER) continue;
            if (kind.packageNames.contains(packageName)) return kind;
        }
        return OTHER;
    }

    private static Set<String> packages(String... names) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        Collections.addAll(set, names);
        return Collections.unmodifiableSet(set);
    }
}
