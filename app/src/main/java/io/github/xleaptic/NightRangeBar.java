package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;

/**
 * 夜间窗口：一条 12:00 → 次日 12:00 的轨道，两个端点（开始 / 结束）。
 * 整点吸附；开始端点最多到结束端点前 1 小时，结束端点最少在开始端点后 1 小时。
 * 配色由调用方按当前方案（主 / A / C）和深浅色传入。
 */
final class NightRangeBar extends View {
    interface Listener { void onRange(int startAxis, int endAxis, boolean finished); }

    private static final int NONE = 0, START = 1, END = 2;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knobRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private int startAxis;
    private int endAxis;
    private int active = NONE;
    private int accent;
    private int trackColor;
    private int knobInner;
    private Listener listener;

    NightRangeBar(Context c, int startAxis, int endAxis) {
        super(c);
        int[] n = SyncScheduleSettings.normalize(startAxis, endAxis);
        this.startAxis = n[0];
        this.endAxis = n[1];
        setClickable(true);
        setColors(Ui.PRIMARY, Ui.CARD2, Ui.ON_PRIMARY);
    }

    void setColors(int accent, int trackColor, int knobInner) {
        this.accent = accent;
        this.trackColor = trackColor;
        this.knobInner = knobInner;
        invalidate();
    }

    void setListener(Listener listener) { this.listener = listener; }

    int startAxis() { return startAxis; }
    int endAxis() { return endAxis; }

    void setRange(int startAxis, int endAxis) {
        int[] n = SyncScheduleSettings.normalize(startAxis, endAxis);
        this.startAxis = n[0];
        this.endAxis = n[1];
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int h = Math.round(44 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), h);
    }

    private float knobR() { return 12 * getResources().getDisplayMetrics().density; }

    private float xOf(int axis) {
        float left = knobR();
        float right = getWidth() - knobR();
        return left + (right - left) * axis / (float) SyncScheduleSettings.AXIS_HOURS;
    }

    @Override protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float cy = getHeight() / 2f;
        float trackH = 8 * d;
        float left = knobR();
        float right = getWidth() - knobR();
        track.setColor(trackColor);
        rect.set(left, cy - trackH / 2f, right, cy + trackH / 2f);
        canvas.drawRoundRect(rect, trackH, trackH, track);

        // Hour ticks, midnight marked taller.
        for (int a = 0; a <= SyncScheduleSettings.AXIS_HOURS; a++) {
            float x = xOf(a);
            boolean midnight = a == 12;
            tick.setColor(a > startAxis && a < endAxis ? knobInner : Ui.TEXT3);
            tick.setAlpha(midnight ? 200 : 90);
            float half = (midnight ? 7 : 3) * d;
            canvas.drawRect(x - 0.5f * d, cy - half, x + 0.5f * d, cy + half, tick);
        }

        fill.setColor(accent);
        rect.set(xOf(startAxis), cy - trackH / 2f, xOf(endAxis), cy + trackH / 2f);
        canvas.drawRoundRect(rect, trackH, trackH, fill);

        drawKnob(canvas, xOf(startAxis), cy, d, active == START);
        drawKnob(canvas, xOf(endAxis), cy, d, active == END);
    }

    private void drawKnob(Canvas canvas, float x, float cy, float d, boolean pressed) {
        knob.setColor(accent);
        canvas.drawCircle(x, cy, knobR() + (pressed ? 2 * d : 0), knob);
        knobRing.setColor(knobInner);
        canvas.drawCircle(x, cy, 4.5f * d, knobRing);
    }

    private int axisAt(float x) {
        float left = knobR();
        float right = getWidth() - knobR();
        float ratio = right <= left ? 0 : (x - left) / (right - left);
        ratio = Math.max(0f, Math.min(1f, ratio));
        return Math.round(ratio * SyncScheduleSettings.AXIS_HOURS);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            float ds = Math.abs(event.getX() - xOf(startAxis));
            float de = Math.abs(event.getX() - xOf(endAxis));
            if (ds < de) active = START;
            else if (de < ds) active = END;
            else active = event.getX() < xOf(startAxis) ? START : END;
            ViewParent p = getParent();
            if (p != null) p.requestDisallowInterceptTouchEvent(true);
            move(event.getX());
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (active != NONE) move(event.getX());
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (active != NONE) {
                if (action == MotionEvent.ACTION_UP) move(event.getX());
                active = NONE;
                invalidate();
                if (listener != null) listener.onRange(startAxis, endAxis, true);
                if (action == MotionEvent.ACTION_UP) performClick();
            }
            ViewParent p = getParent();
            if (p != null) p.requestDisallowInterceptTouchEvent(false);
            return true;
        }
        return super.onTouchEvent(event);
    }

    private void move(float x) {
        int wanted = axisAt(x);
        if (active == START) startAxis = SyncScheduleSettings.clampStartDrag(wanted, endAxis);
        else if (active == END) endAxis = SyncScheduleSettings.clampEndDrag(wanted, startAxis);
        invalidate();
        if (listener != null) listener.onRange(startAxis, endAxis, false);
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
