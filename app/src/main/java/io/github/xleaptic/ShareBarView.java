package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 通用占比堆叠条（v0.7）：睡眠四阶段占比 / 压力状态时长占比等。 */
final class ShareBarView extends View {
    static final class Seg {
        final String label;
        final int color;
        final double value;

        Seg(String label, int color, double value) {
            this.label = label;
            this.color = color;
            this.value = Math.max(0, value);
        }
    }

    private final Seg[] segs;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;

    ShareBarView(Context c, Seg... segs) {
        super(c);
        this.segs = segs == null ? new Seg[0] : segs;
        d = c.getResources().getDisplayMetrics().density;
        setContentDescription("占比条");
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        double total = 0;
        for (Seg s : segs) total += s.value;
        float rad = Math.min(h / 2f, 9 * d);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.CARD2);
        r.set(0, 0, w, h);
        canvas.drawRoundRect(r, rad, rad, paint);
        if (total <= 0) return;
        canvas.save();
        canvas.clipRect(0, 0, w, h);
        float x = 0;
        for (Seg s : segs) {
            if (s.value <= 0) continue;
            float sw = (float) (s.value / total * w);
            paint.setColor(s.color);
            canvas.drawRect(x, 0, x + sw + 0.75f * d, h, paint);
            x += sw;
        }
        canvas.restore();
    }
}