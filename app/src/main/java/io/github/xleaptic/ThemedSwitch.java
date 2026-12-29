package io.github.xleaptic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * Custom switch in two dialects driven by {@link Ui#APPLE}:
 * Apple = white knob with soft halo, knob stretches while pressed, on-track uses Monet primary;
 * Miuix/HyperOS = pill track, big rounded knob, same Monet primary on-state.
 */
final class ThemedSwitch extends View {
    interface OnCheckedChangeListener { void onCheckedChanged(ThemedSwitch button, boolean isChecked); }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private boolean checked, toggleable = true;
    private float pos, stretch;
    private ValueAnimator posAnim, stretchAnim;
    private OnCheckedChangeListener listener;
    private float downX;
    private boolean dragging;

    ThemedSwitch(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        setFocusable(true);
        setContentDescription("开关");
    }

    void setOnCheckedChangeListener(OnCheckedChangeListener l) { listener = l; }

    boolean isChecked() { return checked; }

    void setChecked(boolean value) {
        setChecked(value, true);
    }

    void setChecked(boolean value, boolean animate) {
        if (checked == value) return;
        checked = value;
        if (animate) animatePos(value ? 1f : 0f); else { pos = value ? 1f : 0f; invalidate(); }
        if (listener != null) listener.onCheckedChanged(this, checked);
    }

    void toggle() { setChecked(!checked); }

    @Override public void setClickable(boolean clickable) {
        toggleable = clickable;
        super.setClickable(clickable);
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.42f);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(Math.round(52 * density), Math.round(32 * density));
    }

    private void animatePos(float target) {
        if (posAnim != null) posAnim.cancel();
        posAnim = ValueAnimator.ofFloat(pos, target);
        posAnim.setDuration(UiSpec.MOTION_FAST_MS);
        posAnim.setInterpolator(new DecelerateInterpolator());
        posAnim.addUpdateListener(a -> { pos = (float) a.getAnimatedValue(); invalidate(); });
        posAnim.start();
    }

    private void animateStretch(float target) {
        if (stretchAnim != null) stretchAnim.cancel();
        stretchAnim = ValueAnimator.ofFloat(stretch, target);
        stretchAnim.setDuration(UiSpec.MOTION_MIN_MS);
        stretchAnim.setInterpolator(target > stretch ? new DecelerateInterpolator() : new OvershootInterpolator(1.4f));
        stretchAnim.addUpdateListener(a -> { stretch = (float) a.getAnimatedValue(); invalidate(); });
        stretchAnim.start();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!toggleable || !isEnabled()) return false;
        float pad = 3 * density;
        float left = getWidth() / 2f - 25 * density;
        float travel = 20 * density;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); dragging = false;
                animateStretch(1f);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getX() - downX) > 4 * density) dragging = true;
                if (dragging) {
                    if (posAnim != null) posAnim.cancel();
                    float p = (e.getX() - (left + pad + 13 * density)) / travel;
                    pos = Math.max(0f, Math.min(1f, p));
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                animateStretch(0f);
                if (dragging) setChecked(pos > 0.5f, true);
                else toggle();
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                animateStretch(0f);
                animatePos(checked ? 1f : 0f);
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override public boolean performClick() { return super.performClick(); }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float trackW = 50 * density, trackH = 30 * density;
        float left = (w - trackW) / 2f, top = (h - trackH) / 2f;
        rect.set(left, top, left + trackW, top + trackH);
        int off = MonetPalette.blend(Ui.TEXT3, Ui.CARD, 0.42f);
        int track = pos <= 0f ? off : pos >= 1f ? Ui.PRIMARY : MonetPalette.blend(off, Ui.PRIMARY, pos);
        paint.setColor(track);
        float radius = trackH / 2f;
        canvas.drawRoundRect(rect, radius, radius, paint);

        float r = 13 * density;
        float minX = left + radius, maxX = left + trackW - radius;
        float cx = minX + (maxX - minX) * pos, cy = h / 2f;
        // halo on-state: soft primary glow (Apple) / subtle ring (Miuix)
        if (pos > 0.05f) {
            paint.setColor(MonetPalette.alpha(Ui.PRIMARY, 0.28f * pos));
            canvas.drawCircle(cx, cy, r + 3.2f * density, paint);
        }
        // knob drop shadow
        paint.setColor(MonetPalette.blend(0xff000000, Ui.CARD, 0.16f));
        canvas.drawCircle(cx, cy + 1.2f * density, r, paint);
        // knob (stretches horizontally while pressed)
        paint.setColor(0xffffffff);
        float sx = r * (1f + 0.26f * stretch);
        float sy = r * (1f - 0.05f * stretch);
        rect.set(cx - sx, cy - sy, cx + sx, cy + sy);
        canvas.drawRoundRect(rect, sy, sy, paint);
    }
}