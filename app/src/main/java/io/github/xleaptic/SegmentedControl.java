package io.github.xleaptic;

import android.content.Context;
import android.graphics.Typeface;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Pill segmented control shared by both styles (Apple UISegmentedControl / HyperOS segment look). */
final class SegmentedControl extends LinearLayout {
    interface OnSelect { void onSelect(int index); }

    private final Ui ui;
    private final TextView[] items;
    private final OnSelect callback;
    private int selected;

    SegmentedControl(Context ctx, Ui ui, String[] labels, int initial, OnSelect callback) {
        super(ctx);
        this.ui = ui;
        this.callback = callback;
        this.selected = Math.max(0, Math.min(labels.length - 1, initial));
        setOrientation(HORIZONTAL);
        setBackground(ui.shape(Ui.CARD2, ui.APPLE ? 13 : 16));
        ui.pad(this, 3, 3);
        items = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView t = ui.text(labels[i], 13, Ui.TEXT2, false);
            t.setGravity(android.view.Gravity.CENTER);
            t.setSingleLine(true);
            t.setEllipsize(null);
            t.setIncludeFontPadding(false);
            ui.pad(t, 8, 9);
            t.setOnClickListener(v -> choose(index, true));
            items[i] = t;
            addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        }
        paint();
    }

    void choose(int index, boolean notify) {
        if (index < 0 || index >= items.length || index == selected) return;
        selected = index;
        paint();
        if (notify && callback != null) callback.onSelect(index);
    }

    int selected() { return selected; }

    private void paint() {
        for (int i = 0; i < items.length; i++) {
            boolean on = i == selected;
            items[i].setBackground(on ? ui.shape(Ui.CARD, ui.APPLE ? 11 : 13) : null);
            items[i].setTextColor(on ? Ui.PRIMARY : Ui.TEXT2);
            items[i].setTypeface(Typeface.create(on ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            items[i].setSelected(on);
        }
    }
}