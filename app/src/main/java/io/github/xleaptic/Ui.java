package io.github.xleaptic;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * UI helpers + the active theme roles. Roles are static fields refreshed by {@link ThemeEngine#apply}
 * on every Activity creation; widgets read them while being built, and the Activity is recreated
 * when the user switches style / mode / palette.
 */
final class Ui {
    // ---- active theme roles (never hard-code colours outside AppTheme) ----
    static int BG, CARD, CARD2, TEXT, TEXT2, TEXT3, LINE, RIPPLE;
    static int PRIMARY, ON_PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER_2, SOFT;
    static int DANGER, WARNING, SUCCESS, INFO;
    static int CHART_HEART, CHART_HRV, CHART_SPO2, CHART_TEMP, CHART_PRESSURE;
    static int SLEEP_DEEP, SLEEP_LIGHT, SLEEP_REM, SLEEP_AWAKE;
    static int RING_STEPS, RING_DISTANCE, RING_CALORIES;
    static boolean DARK = false, APPLE = false, MIUIX = true;
    private static int cardRadiusDp = 26, rowRadiusDp = 16, buttonRadiusDp = 26;
    private static AppTheme activeTheme;

    static {
        setTheme(AppTheme.resolve(AppTheme.MIUIX, AppTheme.MODE_LIGHT, AppTheme.PALETTE_MONET, false, 0, null));
    }

    static void setTheme(AppTheme t) {
        activeTheme = t;
        DARK = t.dark;
        APPLE = t.apple;
        MIUIX = t.miuix;
        BG = t.bg; CARD = t.card; CARD2 = t.card2;
        TEXT = t.text; TEXT2 = t.text2; TEXT3 = t.text3; LINE = t.line; RIPPLE = t.ripple;
        PRIMARY = t.primary; ON_PRIMARY = t.onPrimary;
        PRIMARY_CONTAINER = t.primaryContainer;
        ON_PRIMARY_CONTAINER = t.onPrimaryContainer;
        ON_PRIMARY_CONTAINER_2 = t.onPrimaryContainer2;
        SOFT = t.soft;
        DANGER = t.danger; WARNING = t.warning; SUCCESS = t.success; INFO = t.info;
        CHART_HEART = t.chartHeart; CHART_HRV = t.chartHrv; CHART_SPO2 = t.chartSpo2;
        CHART_TEMP = t.chartTemp; CHART_PRESSURE = t.chartPressure;
        SLEEP_DEEP = t.sleepDeep; SLEEP_LIGHT = t.sleepLight; SLEEP_REM = t.sleepRem; SLEEP_AWAKE = t.sleepAwake;
        RING_STEPS = t.ringSteps; RING_DISTANCE = t.ringDistance; RING_CALORIES = t.ringCalories;
        cardRadiusDp = t.cardRadiusDp; rowRadiusDp = t.rowRadiusDp; buttonRadiusDp = t.buttonRadiusDp;
    }

    static AppTheme theme() { return activeTheme; }
    int cardR() { return cardRadiusDp; }
    int rowR() { return rowRadiusDp; }
    int buttonR() { return buttonRadiusDp; }

    /** Themed AlertDialog builder: 28dp rounded card container, light/dark window and accent-tinted buttons. */
    static AlertDialog.Builder dialog(Context ctx) {
        return ThemedDialog.builder(ctx);
    }

    final Context ctx;
    Ui(Context ctx) { this.ctx = ctx; }
    int dp(int n) { return Math.round(ctx.getResources().getDisplayMetrics().density * n); }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    GradientDrawable outline(int fill, int strokeColor, float strokeDp, int radius) {
        GradientDrawable d = shape(fill, radius); d.setStroke(Math.max(1, dp((int) Math.ceil(strokeDp))), strokeColor); return d;
    }
    LinearLayout col() { LinearLayout l = new LinearLayout(ctx); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(ctx); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    void pad(View v, int x, int y) { v.setPadding(dp(x), dp(y), dp(x), dp(y)); }
    void gap(LinearLayout parent, int n) {
        View v = new View(ctx);
        parent.addView(v, dp(n), dp(n));
    }
    TextView text(String value, int sp, int color, boolean bold) {
        TextView v = new TextView(ctx); v.setText(value); v.setTextSize(sp); v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }
    void flex(LinearLayout row, View child) { row.addView(child, new LinearLayout.LayoutParams(0, -2, 1)); }
    void weight(LinearLayout row, View child, float w) { row.addView(child, new LinearLayout.LayoutParams(0, -2, w)); }
    void section(LinearLayout parent, String title) {
        gap(parent, 18); parent.addView(text(title, 17, Ui.TEXT2, true)); gap(parent, 8);
    }
    void click(View v, Runnable action, int color, int radius) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), shape(color, radius), null));
        v.setOnClickListener(w -> action.run());
    }
    /** Card container with the themed corner radius. */
    LinearLayout card() {
        LinearLayout c = col();
        c.setBackground(shape(CARD, cardRadiusDp));
        pad(c, 16, 14);
        return c;
    }
    Button button(String label, boolean primary, Runnable action) {
        Button b = new Button(ctx); b.setAllCaps(false); b.setText(label); b.setTextSize(15);
        b.setTextColor(primary ? ON_PRIMARY : PRIMARY);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        pad(b, 16, 6); b.setStateListAnimator(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                shape(primary ? PRIMARY : CARD2, buttonRadiusDp), null));
        b.setOnClickListener(w -> action.run());
        return b;
    }
    /** Compact pill button (e.g. date arrows, small actions). */
    Button pill(String label, int fill, int textColor, Runnable action) {
        Button b = new Button(ctx); b.setAllCaps(false); b.setText(label); b.setTextSize(14);
        b.setTextColor(textColor); b.setMinHeight(dp(40)); b.setMinimumHeight(dp(40));
        pad(b, 14, 4); b.setStateListAnimator(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE), shape(fill, 24), null));
        b.setOnClickListener(w -> action.run());
        return b;
    }
    void enable(View v, boolean on) { v.setEnabled(on); v.setAlpha(on ? 1f : .42f); }
}