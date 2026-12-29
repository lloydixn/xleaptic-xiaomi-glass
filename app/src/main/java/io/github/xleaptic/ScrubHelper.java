package io.github.xleaptic;

import android.view.MotionEvent;
import android.view.View;

/**
 * 图表横向拖动 scrub 的触摸控制器（v0.6）：
 * <ul>
 *   <li>横向位移超过 6dp 且大于纵向位移才进入拖动，并 requestDisallowInterceptTouchEvent 防止与 ScrollView 纵滑冲突；</li>
 *   <li>纵滑不拦截，交给外层 ScrollView；未拖动（点按）仍触发 performClick；</li>
 *   <li>吸附最近数据点 → 气泡显示「时间 · 数值」；</li>
 *   <li>松手：普通图表 {@link #FADE_MS}（约 0.8s）后淡出并清除游标（{@link Scrubbable#scrubPersist()} == false），时间卷轴保留游标；</li>
 *   <li>无障碍：吸附点变化时 announceForAccessibility("HH:mm 心率 68 bpm")。</li>
 * </ul>
 */
final class ScrubHelper {
    static final float SLOP_DP = 6f;
    /** 松手后气泡/游标保留时长：约 0.8s 后淡出。 */
    static final long FADE_MS = 800L;

    private ScrubHelper() {}

    /**
     * 淡出透明度纯函数：elapsed=0 时 alpha=1，经过 durationMs 后线性降到 0，超出/越界均 clamp 到 [0,1]。
     * durationMs &lt;= 0 视为已完全淡出（返回 0）。供 JVM 单测与自定义淡出动画复用。
     */
    static float fadeAlpha(long elapsedMs, long durationMs) {
        if (durationMs <= 0) return 0f;
        if (elapsedMs <= 0) return 1f;
        if (elapsedMs >= durationMs) return 0f;
        return 1f - (float) elapsedMs / (float) durationMs;
    }

    static void install(final View view) {
        if (!(view instanceof Scrubbable)) return;
        final Scrubbable s = (Scrubbable) view;
        final ScrubBubble bubble = new ScrubBubble(view.getContext());
        final float density = view.getResources().getDisplayMetrics().density;
        final float[] down = new float[2];
        final boolean[] dragging = {false};
        final ScrubData.Point[] last = {null};

        view.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getX();
                    down[1] = e.getY();
                    dragging[0] = false;
                    bubble.cancelPending();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - down[0], dy = e.getY() - down[1];
                    if (!dragging[0]) {
                        if (Math.abs(dx) > SLOP_DP * density && Math.abs(dx) > Math.abs(dy)) {
                            dragging[0] = true;
                            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                        } else {
                            return true; // vertical: let ScrollView intercept
                        }
                    }
                    float left = s.scrubPlotLeft(), width = s.scrubPlotWidth();
                    float x = Math.max(left, Math.min(left + width, e.getX()));
                    ScrubData.Point p = s.scrubbedNearest(ScrubData.minuteAt(x, left, width));
                    if (p == null) {
                        s.setScrubCursor(null);
                        bubble.hideNow();
                        v.invalidate();
                        return true;
                    }
                    s.setScrubCursor(p);
                    v.invalidate();
                    String time = ScrubData.fmtTime(p.minute);
                    String detail = s.scrubSnapshot(p);
                    if (detail == null || detail.isEmpty()) detail = p.detail;
                    bubble.show(v, x, s.scrubPlotTop(), time, p.text, detail, s.scrubColor());
                    if (last[0] != p) {
                        last[0] = p;
                        v.announceForAccessibility(time + " " + s.scrubLabel() + " " + p.text);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    boolean wasDragging = dragging[0];
                    dragging[0] = false;
                    if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                    if (!wasDragging) {
                        bubble.hideNow();
                        if (e.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
                        return true;
                    }
                    if (s.scrubPersist()) {
                        bubble.hideNow();
                    } else {
                        bubble.scheduleHide(FADE_MS, () -> {
                            s.setScrubCursor(null);
                            last[0] = null;
                            v.invalidate();
                        });
                    }
                    return true;
                }
                default:
                    return false;
            }
        });
        view.setClickable(true);
    }
}
