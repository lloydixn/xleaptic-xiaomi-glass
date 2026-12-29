package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * 活动三环（v0.6.1）：步数（外）/ 里程（中）/ 热量（内）完成度 + 中心步数；
 * 进度 &lt; 0 表示该项无数据，只画轨道。中心数字 + 「步数」小字整体收进最内圈半径 0.78 倍以内，
 * 按位数自动缩字号；环宽与环间距按视图尺寸重算，不与文字重叠。
 */
final class ActivityRingsView extends View {
    private final float[] progress;
    private final int[] colors;
    private final String centerValue, centerLabel;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float d, sd;

    ActivityRingsView(Context c, float steps, float distance, float calories, String centerValue, String centerLabel) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        progress = new float[]{steps, distance, calories};
        colors = new int[]{Ui.RING_STEPS, Ui.RING_DISTANCE, Ui.RING_CALORIES};
        this.centerValue = centerValue == null ? "—" : centerValue;
        this.centerLabel = centerLabel == null ? "" : centerLabel;
        setContentDescription("活动三环，步数 " + this.centerValue);
    }

    /**
     * 中心数字字号纯函数（可单测）：在最内圈可用直径（innerRadiusPx × 2 × 0.78）内按字符数反推 em，
     * 并限制在 [0.16R, 0.56R] 区间；位数越多字号越小，保证 9999 / 12345 不溢出内圈。
     */
    static float centerTextSize(float innerRadiusPx, String value) {
        if (innerRadiusPx <= 0) return 0;
        String v = value == null || value.isEmpty() ? "—" : value;
        int chars = v.length();
        float available = innerRadiusPx * 2f * 0.78f;
        float em = available / Math.max(1, chars * 0.58f);
        float max = innerRadiusPx * 0.56f;
        float min = innerRadiusPx * 0.16f;
        return Math.max(min, Math.min(max, em));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (size <= 0) return;
        // 环宽 / 环间距按 108dp 级视图重算：外环 → 内圈依次排布。
        float stroke = Math.max(7 * d, size * 0.09f);
        float gap = Math.max(3 * d, size * 0.05f);
        float innerR = size / 2f - stroke / 2f - 2 * (stroke + gap);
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

        // 中心数字 + 小字标签，整体收进 innerR 0.78 倍内。
        float valueSize = centerTextSize(innerR, centerValue);
        float labelSize = Math.max(9 * sd, innerR * 0.16f);
        float labelH = innerR * 0.34f;
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextSize(valueSize);
        paint.setColor(Ui.TEXT);
        canvas.drawText(centerValue, cx, cy - labelH * 0.2f + valueSize * 0.36f, paint);
        if (!centerLabel.isEmpty()) {
            paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            paint.setTextSize(labelSize);
            paint.setColor(Ui.TEXT2);
            canvas.drawText(centerLabel, cx, cy + labelH * 0.8f + labelSize * 0.36f, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }
}
