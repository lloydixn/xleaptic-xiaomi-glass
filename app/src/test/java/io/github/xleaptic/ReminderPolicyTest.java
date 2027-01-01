package io.github.xleaptic;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ReminderPolicyTest {

    @Test public void firstNotificationRemindsAndBurstDuplicateBlocked() {
        ReminderPolicy.Deduper d = new ReminderPolicy.Deduper();
        assertTrue(d.shouldRemind("com.tencent.mm", "0|wx|1", "Alice 你好", false, 10_000));
        assertFalse(d.shouldRemind("com.tencent.mm", "0|wx|1", "Alice 你好", false, 10_500));
        assertFalse(d.shouldRemind("com.tencent.mm", "0|wx|1", "Alice 你好 在吗", false, 11_000));
    }

    @Test public void copyVerificationCodeUpdateDoesNotRemindAgain() {
        ReminderPolicy.Deduper d = new ReminderPolicy.Deduper();
        String first = "10690000 您的验证码是 482916";
        assertTrue(d.shouldRemind("com.android.mms", "sms-key-1", first, false, 100_000));
        // 30s 后用户点「复制验证码」，同一条通知文本更新
        assertFalse(d.shouldRemind("com.android.mms", "sms-key-1",
                "10690000 您的验证码是 482916 已复制到剪贴板", false, 130_000));
        assertFalse(d.shouldRemind("com.android.mms", "sms-key-1",
                "已复制 10690000 您的验证码是 482916", false, 150_000));
        assertFalse(d.shouldRemind("com.android.mms", "sms-key-1",
                first, false, 160_000));
    }

    @Test public void newSmsWithSameNotificationIdOrDifferentSenderStillReminds() {
        ReminderPolicy.Deduper d = new ReminderPolicy.Deduper();
        assertTrue(d.shouldRemind("com.android.mms", "sms-fixed-id", "10690000 验证码 482916", false, 100_000));
        // 10s 后同 App 复用同一通知 id 发来另一条完全不同的短信：不能被误杀
        assertTrue(d.shouldRemind("com.android.mms", "sms-fixed-id", "10086 您本月话费账单已出，余额 32.5 元", false, 110_000));
        // 新 key 但文本完全相同且在 15s 内容指纹窗内：拦截防双源重复
        assertFalse(d.shouldRemind("com.android.mms", "sms-other-id", "10086 您本月话费账单已出，余额 32.5 元", false, 112_000));
        // 超过 15s 后新的 key 收到相同内容：放行
        assertTrue(d.shouldRemind("com.android.mms", "sms-third-id", "10086 您本月话费账单已出，余额 32.5 元", false, 130_000));
    }

    @Test public void onlyAlertOnceUpdateAndVeryShortEchoHandled() {
        ReminderPolicy.Deduper d = new ReminderPolicy.Deduper();
        assertTrue(d.shouldRemind("com.tencent.mm", "wx1", "张三 在吗", false, 10_000));
        assertFalse(d.shouldRemind("com.tencent.mm", "wx1", "张三 有新回复", true, 20_000));

        assertFalse(ReminderPolicy.isContentUpdate("1", "11"));
        assertTrue(ReminderPolicy.isContentUpdate("验证码 1234", "验证码 1234 已复制"));
    }

    @Test public void callNotificationsNeverGoThroughMessagePush() {
        assertTrue(ReminderPolicy.isCallOrDialerNotification("com.android.dialer", null));
        assertTrue(ReminderPolicy.isCallOrDialerNotification("com.any.dialer", "call"));
        assertFalse(ReminderPolicy.isCallOrDialerNotification("com.tencent.mm", "msg"));
        assertFalse(ReminderPolicy.isCallOrDialerNotification("com.ss.android.ugc.aweme", null));
    }

    @Test public void truncateForPushLimitsChunksWithoutBreakingUtf8() {
        // ASCII 200 → 132 字节
        StringBuilder ascii = new StringBuilder();
        for (int i = 0; i < 200; i++) ascii.append('a');
        String cutAscii = ReminderPolicy.truncateForPush(ascii.toString(), ReminderPolicy.MESSAGE_MAX_UTF8_BYTES);
        assertEquals(132, cutAscii.getBytes(StandardCharsets.UTF_8).length);

        // 中文 100 字 → <= 132 字节且都是完整汉字（无替换乱码字符）
        StringBuilder cn = new StringBuilder();
        for (int i = 0; i < 100; i++) cn.append("验");
        String cutCn = ReminderPolicy.truncateForPush(cn.toString(), ReminderPolicy.MESSAGE_MAX_UTF8_BYTES);
        byte[] b = cutCn.getBytes(StandardCharsets.UTF_8);
        assertTrue(b.length <= ReminderPolicy.MESSAGE_MAX_UTF8_BYTES);
        assertEquals(cutCn, new String(b, StandardCharsets.UTF_8));
        assertFalse(cutCn.contains("\uFFFD"));
        assertTrue((b.length + 10) / 11 <= 12); // 分片数不超过 12

        // emoji + 中文混合
        String mix = "通知🎉🎉🎉验证码 123456 🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀";
        String cutMix = ReminderPolicy.truncateForPush(mix, 20);
        assertEquals(cutMix, new String(cutMix.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
    }

    @Test public void oemMediaFilterBlocksFlagsCategoriesMediaStyleAndLowImportance() {
        assertEquals("L2_FOREGROUND_SERVICE",
                ReminderPolicy.mediaFilterDropReason("x", 0x40, null, null, false, 3, "a", "b"));
        assertEquals("L2_NO_CLEAR",
                ReminderPolicy.mediaFilterDropReason("x", 0x20, null, null, false, 3, "a", "b"));
        assertEquals("L2_GROUP_SUMMARY",
                ReminderPolicy.mediaFilterDropReason("x", 0x200, null, null, false, 3, "a", "b"));
        assertEquals("L3_TRANSPORT",
                ReminderPolicy.mediaFilterDropReason("com.ss.android.ugc.aweme", 0, "transport", null, false, 3, "a", "b"));
        assertEquals("L3_MEDIA_STYLE",
                ReminderPolicy.mediaFilterDropReason("com.ss.android.ugc.aweme", 0, null,
                        "android.app.Notification$MediaStyle", false, 3, "a", "b"));
        assertEquals("L3_MEDIA_STYLE",
                ReminderPolicy.mediaFilterDropReason("com.ss.android.ugc.aweme", 0, null, null, true, 3, "a", "b"));
        assertEquals("L4_IMPORTANCE_LOW",
                ReminderPolicy.mediaFilterDropReason("com.ss.android.ugc.aweme", 0, null, null, false, 2, "a", "b"));
        assertEquals("L4_IMPORTANCE_LOW",
                ReminderPolicy.mediaFilterDropReason("x", 0, null, null, false, 1, "a", "b"));
        assertNull(ReminderPolicy.mediaFilterDropReason("x", 0, null, null, false, 3, "a", "b"));
    }

    @Test public void oemDouyinTextFilterOnlyHitsDouyinNonMessageNotWechat() {
        assertEquals("L5_DOUYIN_MEDIA_TEXT",
                ReminderPolicy.mediaFilterDropReason("com.ss.android.ugc.aweme", 0, null, null, false, 3, "抖音", "视频正在播放"));
        assertEquals("L5_DOUYIN_MEDIA_TEXT",
                ReminderPolicy.mediaFilterDropReason("com.ss.android.ugc.aweme.lite", 0, null, null, false, 3, "TA 正在直播中", "快来"));
        // 抖音私信 category="msg" 不误杀
        assertNull(ReminderPolicy.mediaFilterDropReason("com.ss.android.ugc.aweme", 0, "msg", null, false, 3,
                "好友小明", "我在直播间等你"));
        // 微信聊天里出现「正在直播」不触发抖音过滤
        assertNull(ReminderPolicy.mediaFilterDropReason("com.tencent.mm", 0, null, null, false, 3,
                "张三", "我正在直播呢"));
    }
}
