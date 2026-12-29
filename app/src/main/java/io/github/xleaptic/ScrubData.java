package io.github.xleaptic;

import java.util.List;
import java.util.Locale;

/** 拖动 scrub 的纯数学部分（可单测）：分钟 ↔ 像素、最近点吸附、时间格式化。 */
final class ScrubData {
    static final float DAY_MINUTES = 1440f;

    private ScrubData() {}

    static final class Point {
        final float minute;
        final double value;
        final String text;   // 已格式化的「值 + 单位」，如 "68 bpm"
        final String detail; // 可选补充说明

        Point(float minute, double value, String text, String detail) {
            this.minute = minute;
            this.value = value;
            this.text = text;
            this.detail = detail;
        }
    }

    static float minuteAt(float x, float plotLeft, float plotWidth) {
        if (plotWidth <= 0) return 0f;
        float m = (x - plotLeft) / plotWidth * DAY_MINUTES;
        return Math.max(0f, Math.min(DAY_MINUTES, m));
    }

    /** 找到 minutes 升序列表中离目标分钟最近的点（屏幕像素距离最小等价于分钟距离最小）。 */
    static Point nearest(List<Point> points, float minute) {
        if (points == null || points.isEmpty()) return null;
        Point best = null;
        float bestD = Float.MAX_VALUE;
        for (Point p : points) {
            float d = Math.abs(p.minute - minute);
            if (d < bestD) { bestD = d; best = p; }
        }
        return best;
    }

    /** 四舍五入到最近整分钟并格式化 HH:mm（1440 → 23:59 以防越界显示）。 */
    static String fmtTime(float minute) {
        int m = Math.round(minute);
        m = Math.max(0, Math.min(1439, m));
        return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60);
    }
}