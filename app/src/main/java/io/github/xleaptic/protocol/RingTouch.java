package io.github.xleaptic.protocol;

import java.util.function.Consumer;

/** Android smart-touch mode and unsolicited custom-button notifications. */
public final class RingTouch {
    public static final int EVENT_MODE = 9;
    /** 连击归组窗口：兼顾双击响应速度与三击连续判定；三击仍在第 3 下立即触发，不再额外等待。 */
    public static final long TAP_WINDOW_MS = 400;
    private int taps;
    private long lastTap;

    public static byte[] readMode() {
        return RingProtocol.command(59, 1, 0);
    }

    public static byte[] writeMode(int mode) {
        if (mode < 0 || mode > 255) throw new IllegalArgumentException("手势模式超出范围");
        return RingProtocol.command(59, 2, 0, mode);
    }

    /** A delayed write acknowledgement uses the same opcode. Only a read reply contains the mode. */
    public static Integer modeFromReply(byte[] frame) {
        if (!RingProtocol.matches(frame, 59) || RingProtocol.errorCode(frame) >= 0
                || frame[1] != 1 || frame[2] != 0) return null;
        return frame[3] & 255;
    }

    public static int buttonEvent(byte[] frame) {
        if (frame.length != 16 || (frame[0] != 0x73 && frame[0] != 0x78)
                || frame[1] != 0x2d || !RingProtocol.matches(frame, frame[0])) return 0;
        int event = frame[2] & 255;
        return event >= 1 && event <= 4 ? event : 0;
    }

    /** 距离本组收尾截止还剩多少毫秒；0 表示已到点或已超窗。 */
    public static long remainingWindow(long lastTap, long now) {
        long left = TAP_WINDOW_MS - (now - lastTap);
        return left > 0L ? left : 0L;
    }

    /** Consecutive taps are delivered exactly once, after the last possible grouping. */
    public void accept(int event, long now, Consumer<Gesture> output) {
        if (event == 3) {
            if (taps > 0 && now - lastTap > TAP_WINDOW_MS) flush(output);
            lastTap = now;
            if (++taps == 3) {
                reset();
                output.accept(Gesture.TRIPLE_TAP);
            }
        } else if (event == 1 || event == 2 || event == 4) {
            flush(output);
            output.accept(event == 1 ? Gesture.SWIPE_DOWN : event == 2 ? Gesture.SWIPE_UP : Gesture.LONG_PRESS);
        }
    }

    public boolean hasPendingTaps() { return taps != 0; }

    public void flush(Consumer<Gesture> output) {
        int count = taps;
        reset();
        if (count > 0) output.accept(count == 1 ? Gesture.SINGLE_TAP : Gesture.DOUBLE_TAP);
    }

    public void reset() { taps = 0; }
}
