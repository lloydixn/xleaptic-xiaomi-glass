package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** Single ring with centred value + label (sleep score / deep-sleep ratio). */
final class DonutRing extends View {
    private final int color;
    private final float progress;
    private final String value, label;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float d, sd;

    /** progress 0..1, or negative to draw the track only (no fabricated score). */
    DonutRing(Context c, int color, float progress, String value, String label) {
        super(c);
        this.color = color;
        this.progress = progress;
        this.value = value;
        this.label = label;
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        setContentDescription(label + " " + value);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float stroke = 11 * d;
        float radius = size / 2f - stroke / 2f - 2 * d;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Ui.LINE);
        canvas.drawCircle(cx, cy, radius, paint);
        if (progress > 0) {
            paint.setColor(color);
            oval.set(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawArc(oval, -90, 360f * Math.min(1f, progress), false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(22 * sd);
        canvas.drawText(value, cx, cy + 4 * sd, paint);
        paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        paint.setTextSize(11 * sd);
        paint.setColor(Ui.TEXT2);
        canvas.drawText(label, cx, cy + 18 * sd, paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }
}