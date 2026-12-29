package io.github.xleaptic;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/**
 * 拖动气泡：悬浮圆角卡片（主题卡片底色 + 轻描边），显示「时间 · 数值」，跟随手指横向位置。
 * 不抢焦点、不拦截触摸；由 {@link ScrubHelper} 驱动显示/淡出。
 */
final class ScrubBubble {
    private final Context ctx;
    private final Ui ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PopupWindow popup;
    private LinearLayout content;
    private View dot;
    private TextView timeView, valueView, detailView;
    private Runnable pendingHide;

    ScrubBubble(Context ctx) {
        this.ctx = ctx;
        this.ui = new Ui(ctx);
    }

    void show(View anchor, float xInAnchor, float yInAnchor, String time, String value, String detail, int color) {
        ensureView();
        dot.setBackground(circle(color));
        timeView.setText(time);
        valueView.setText(value);
        if (detail == null || detail.isEmpty()) {
            detailView.setVisibility(View.GONE);
        } else {
            detailView.setVisibility(View.VISIBLE);
            detailView.setText(detail);
        }
        int maxW = Math.max(ui.dp(120), screenWidth() - ui.dp(32));
        content.measure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int w = content.getMeasuredWidth(), h = content.getMeasuredHeight();
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        int x = (int) (loc[0] + xInAnchor - w / 2f);
        int y = (int) (loc[1] + yInAnchor - h - ui.dp(6));
        x = Math.max(ui.dp(6), Math.min(screenWidth() - w - ui.dp(6), x));
        if (y < ui.dp(24)) y = (int) (loc[1] + anchor.getHeight() - yInAnchor + ui.dp(16));
        try {
            if (popup.isShowing()) popup.update(x, y, w, h);
            else popup.showAtLocation(anchor, Gravity.TOP | Gravity.START, x, y);
        } catch (RuntimeException ignored) {
            // Anchor detached / window token gone: the bubble is purely visual.
        }
    }

    void scheduleHide(long delayMs, Runnable onHidden) {
        cancelPending();
        pendingHide = () -> {
            onHidden.run();
            fadeOut();
        };
        handler.postDelayed(pendingHide, delayMs);
    }

    void cancelPending() {
        if (pendingHide != null) {
            handler.removeCallbacks(pendingHide);
            pendingHide = null;
        }
    }

    void hideNow() {
        cancelPending();
        if (popup != null && popup.isShowing()) {
            try { popup.dismiss(); } catch (RuntimeException ignored) {}
        }
    }

    private void fadeOut() {
        if (content == null) return;
        // 淡出动画本身短促；总保留时长由 ScrubHelper.FADE_MS 控制，动画时长不超过该值。
        long fadeMs = Math.min(260L, ScrubHelper.FADE_MS);
        content.animate().alpha(0f).setDuration(fadeMs).withEndAction(() -> {
            if (popup != null && popup.isShowing()) {
                try { popup.dismiss(); } catch (RuntimeException ignored) {}
            }
        }).start();
    }

    private void ensureView() {
        if (popup != null) return;
        content = ui.col();
        content.setAlpha(1f);
        GradientDrawable bg = ui.outline(Ui.CARD, MonetPalette.alpha(Ui.TEXT3, 0.35f), 1f, 14);
        content.setBackground(bg);
        content.setElevation(ui.dp(6));
        ui.pad(content, 12, 8);

        LinearLayout row = ui.row();
        dot = new View(ctx);
        row.addView(dot, ui.dp(8), ui.dp(8));
        ui.gap(row, 6);
        timeView = ui.text("", 13, Ui.TEXT, true);
        row.addView(timeView);
        ui.gap(row, 8);
        valueView = ui.text("", 13, Ui.TEXT, true);
        row.addView(valueView);
        content.addView(row);
        detailView = ui.text("", 11, Ui.TEXT2, false);
        content.addView(detailView);

        content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), content.getPaddingRight(), content.getPaddingBottom());
        popup = new PopupWindow(content, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false);
        popup.setTouchable(false);
        popup.setFocusable(false);
        popup.setOutsideTouchable(false);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        popup.setElevation(ui.dp(8));
    }

    private GradientDrawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private int screenWidth() {
        return ctx.getResources().getDisplayMetrics().widthPixels;
    }
}