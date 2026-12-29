package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 全天情绪分布条（v0.6）：48 槽（30 分钟/槽），正向 success / 中立 warning / 负向 danger；无数据槽画轨道色。 */
final class MoodStripView extends View {
    private final float[] slots;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private int valid;

    MoodStripView(Context c, float[] slots) {
        super(c);
        this.slots = slots == null ? new float[EmotionEngine.SLOTS] : slots;
        d = c.getResources().getDisplayMetrics().density;
        for (float v : this.slots) if (!Float.isNaN(v)) valid++;
        setContentDescription(valid == 0 ? "全天情绪分布：暂无数据" : "全天情绪分布，有效时段 " + valid + " / 48");
    }

    static int colorOf(float v) {
        if (Float.isNaN(v)) return Ui.LINE;
        if (v >= EmotionEngine.POS_THRESHOLD) return Ui.SUCCESS;
        if (v < EmotionEngine.NEG_THRESHOLD) return Ui.DANGER;
        return Ui.WARNING;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        int n = EmotionEngine.SLOTS;
        float gap = 1.2f * d;
        float slot = (w - gap * (n - 1)) / n;
        float top = 2 * d, bottom = h - 2 * d;
        paint.setStyle(Paint.Style.FILL);
        RectF r = new RectF();
        for (int i = 0; i < n; i++) {
            float x = i * (slot + gap);
            float v = i < slots.length ? slots[i] : Float.NaN;
            paint.setColor(colorOf(v));
            float radius = Math.min(2.2f * d, slot / 2f);
            r.set(x, top, x + slot, bottom);
            canvas.drawRoundRect(r, radius, radius, paint);
        }
    }
}