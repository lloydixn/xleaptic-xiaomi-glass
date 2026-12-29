package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * T12 底部导航：Apple 悬浮玻璃胶囊 / Miuix 通栏底栏；选中胶囊（Apple 整项，Miuix 图标盒）
 * 使用 220ms 动画在三个 tab 之间滑动。
 */
final class BottomNavView extends FrameLayout {
    interface OnSelect { void onSelect(int index); }

    private final Ui ui;
    private final boolean apple;
    private final FrameLayout inner;
    private final LinearLayout row;
    private final View indicator;
    private final LinearLayout[] items;
    private final FrameLayout[] boxes;
    private final GlyphView[] glyphs;
    private final TextView[] labels;
    private final OnSelect callback;
    private int selected;
    private boolean placed;
    private ValueAnimator anim;
    private float curLeft, curTop, curWidth, curHeight;
    private int lastW, lastH;

    BottomNavView(Context c, Ui ui, String[] titles, String[] glyphNames, int initial, OnSelect callback) {
        super(c);
        this.ui = ui;
        this.apple = ui.APPLE;
        this.callback = callback;
        this.selected = Math.max(0, Math.min(titles.length - 1, initial));

        if (apple) {
            GradientDrawable glass = new GradientDrawable();
            glass.setShape(GradientDrawable.RECTANGLE);
            glass.setCornerRadius(ui.dp(31));
            glass.setColor(MonetPalette.blend(Ui.CARD, Ui.BG, 0.14f));
            glass.setStroke(Math.max(1, ui.dp(1)), MonetPalette.alpha(0xffffffff, ui.DARK ? 0.10f : 0.60f));
            setBackground(glass);
            setElevation(ui.dp(8));
            ui.pad(this, 6, 6);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ui.dp(62));
            lp.setMargins(ui.dp(22), 0, ui.dp(22), ui.dp(10));
            setLayoutParams(lp);
        } else {
            setBackgroundColor(Ui.CARD);
            ui.pad(this, 10, 8);
            setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        }

        inner = new FrameLayout(c);
        addView(inner, new LayoutParams(-1, apple ? -1 : -2));

        indicator = new View(c);
        indicator.setBackground(ui.shape(Ui.SOFT, apple ? 28 : 14));
        inner.addView(indicator, new LayoutParams(0, 0));

        row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(apple ? Gravity.CENTER : Gravity.CENTER_HORIZONTAL);
        inner.addView(row, new LayoutParams(-1, apple ? -1 : -2));

        items = new LinearLayout[titles.length];
        boxes = new FrameLayout[titles.length];
        glyphs = new GlyphView[titles.length];
        labels = new TextView[titles.length];
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            LinearLayout item = ui.col();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setContentDescription(titles[i] + "页");
            FrameLayout box = new FrameLayout(c);
            GlyphView glyph = new GlyphView(c, glyphNames[i], Ui.TEXT2, 21);
            box.addView(glyph, new LayoutParams(ui.dp(21), ui.dp(21), Gravity.CENTER));
            item.addView(box, new LinearLayout.LayoutParams(ui.dp(46), ui.dp(28)));
            TextView label = ui.text(titles[i], 11, Ui.TEXT2, false);
            label.setGravity(Gravity.CENTER);
            item.addView(label);
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(Ui.RIPPLE), null, null));
            item.setOnClickListener(v -> {
                if (callback != null) callback.onSelect(index);
            });
            if (apple) item.setGravity(Gravity.CENTER);
            else item.setPadding(0, ui.dp(2), 0, ui.dp(2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, apple ? -1 : -2, 1);
            row.addView(item, lp);
            items[i] = item;
            boxes[i] = box;
            glyphs[i] = glyph;
            labels[i] = label;
        }
        paintItems();
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != lastW || b - t != lastH) {
                lastW = r - l;
                lastH = b - t;
                placed = false;
                post(() -> reposition(selected, false));
            }
        });
    }

    void setSelected(int index, boolean animate) {
        if (index < 0 || index >= items.length) return;
        int old = selected;
        selected = index;
        paintItems();
        if (!placed) {
            post(() -> reposition(selected, false));
        } else if (old != index) {
            reposition(index, animate);
        }
    }

    private void paintItems() {
        for (int i = 0; i < items.length; i++) {
            boolean on = i == selected;
            glyphs[i].setColor(on ? Ui.PRIMARY : Ui.TEXT2);
            labels[i].setTextColor(on ? Ui.PRIMARY : Ui.TEXT2);
            labels[i].setTypeface(Typeface.create(on ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            items[i].setSelected(on);
        }
    }

    private void reposition(int index, boolean animate) {
        if (index < 0 || index >= items.length) return;
        LinearLayout item = items[index];
        if (item.getWidth() <= 0 || row.getWidth() <= 0) {
            post(() -> reposition(selected, false));
            return;
        }
        float targetLeft, targetTop, targetWidth, targetHeight;
        if (apple) {
            targetLeft = item.getLeft();
            targetTop = item.getTop();
            targetWidth = item.getWidth();
            targetHeight = item.getHeight();
        } else {
            FrameLayout box = boxes[index];
            targetLeft = item.getLeft() + box.getLeft();
            targetTop = item.getTop() + box.getTop();
            targetWidth = box.getWidth();
            targetHeight = box.getHeight();
        }
        if (targetWidth <= 0 || targetHeight <= 0) {
            post(() -> reposition(selected, false));
            return;
        }
        if (anim != null) anim.cancel();
        if (!placed || !animate) {
            curLeft = targetLeft; curTop = targetTop; curWidth = targetWidth; curHeight = targetHeight;
            applyIndicator();
            placed = true;
            return;
        }
        final float startLeft = curLeft, startTop = curTop, startW = curWidth, startH = curHeight;
        final float endLeft = targetLeft, endTop = targetTop, endW = targetWidth, endH = targetHeight;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(UiSpec.MOTION_MS);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(v -> {
            float f = (float) v.getAnimatedValue();
            curLeft = startLeft + (endLeft - startLeft) * f;
            curTop = startTop + (endTop - startTop) * f;
            curWidth = startW + (endW - startW) * f;
            curHeight = startH + (endH - startH) * f;
            applyIndicator();
        });
        anim = a;
        a.start();
    }

    private void applyIndicator() {
        LayoutParams lp = (LayoutParams) indicator.getLayoutParams();
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = Math.round(curLeft);
        lp.topMargin = Math.round(curTop);
        lp.width = Math.max(1, Math.round(curWidth));
        lp.height = Math.max(1, Math.round(curHeight));
        indicator.setLayoutParams(lp);
    }
}