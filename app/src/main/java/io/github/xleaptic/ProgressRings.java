package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Three concentric activity rings: steps (outer) / distance (middle) / calories (inner). */
final class ProgressRings extends View {
    private final float[] progress;
    private final int[] colors;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float d;

    /** Progress values 0..1; a negative value means "no data" (track only). */
    ProgressRings(Context c, float steps, float distance, float calories) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        progress = new float[]{steps, distance, calories};
        colors = new int[]{Ui.RING_STEPS, Ui.RING_DISTANCE, Ui.RING_CALORIES};
        setContentDescription("活动三环");
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float stroke = 9 * d;
        float gap = 4.5f * d;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 3; i++) {
            float radius = size / 2f - stroke / 2f - i * (stroke + gap);
            if (radius <= 0) continue;
            paint.setStrokeWidth(stroke);
            paint.setColor(MonetPalette.alpha(colors[i], 0.16f));
            canvas.drawCircle(cx, cy, radius, paint);
            float p = progress[i];
            if (p <= 0) continue;
            paint.setColor(colors[i]);
            oval.set(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawArc(oval, -90, 360f * Math.min(1f, p), false, paint);
        }
    }
}