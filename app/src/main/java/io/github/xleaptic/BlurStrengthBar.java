package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** 外观页卡片模糊度：圆角轨道 + 主题色进度 + 圆形滑块，跟随当前风格。 */
final class BlurStrengthBar extends View {
    interface Listener { void onStrength(int value, boolean finished); }

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private int value;
    private Listener listener;

    BlurStrengthBar(Context c, int value) {
        super(c);
        this.value = clamp(value);
        setClickable(true);
    }

    void setListener(Listener listener) { this.listener = listener; }

    int value() { return value; }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int h = Math.round(36 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), h);
    }

    @Override protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float cy = getHeight() / 2f;
        float trackH = 8 * d;
        float knobR = 11 * d;
        float left = knobR;
        float right = getWidth() - knobR;
        track.setColor(Ui.CARD2);
        rect.set(left, cy - trackH / 2f, right, cy + trackH / 2f);
        canvas.drawRoundRect(rect, trackH, trackH, track);
        float x = left + (right - left) * value / 100f;
        fill.setColor(Ui.PRIMARY);
        rect.set(left, cy - trackH / 2f, x, cy + trackH / 2f);
        canvas.drawRoundRect(rect, trackH, trackH, fill);
        knob.setColor(Ui.PRIMARY);
        canvas.drawCircle(x, cy, knobR, knob);
        knobRing.setColor(Ui.ON_PRIMARY);
        canvas.drawCircle(x, cy, 4.5f * d, knobRing);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            float d = getResources().getDisplayMetrics().density;
            float knobR = 11 * d;
            float left = knobR;
            float right = getWidth() - knobR;
            float ratio = right <= left ? 0 : (event.getX() - left) / (right - left);
            value = clamp(Math.round(ratio * 100f));
            invalidate();
            boolean finished = action == MotionEvent.ACTION_UP;
            if (listener != null) listener.onStrength(value, finished);
            if (finished) performClick();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    private static int clamp(int v) { return Math.max(0, Math.min(100, v)); }
}
