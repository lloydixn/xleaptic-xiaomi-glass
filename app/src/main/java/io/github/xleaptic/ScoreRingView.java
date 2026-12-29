package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * 今日状态评分大环（v0.6）：0–100 圆弧 + 中心大数字 + 等级词；score &lt; 0 时只画虚线轨道并显示
 * 「校准中 / 暂无数据」，不显示数字。
 */
final class ScoreRingView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float d, sd;
    private int score = -1;
    private String grade = "暂无数据";
    private float sweep;

    ScoreRingView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        sd = c.getResources().getDisplayMetrics().scaledDensity;
        setContentDescription("今日状态评分 " + grade);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void setScore(int score, String grade) {
        this.score = score;
        this.grade = grade == null ? "" : grade;
        sweep = score < 0 ? 0 : Math.max(0, Math.min(100, score)) * 3.6f;
        setContentDescription(score < 0 ? "今日状态评分 " + this.grade
                : "今日状态评分 " + score + " 分，" + this.grade);
        invalidate();
    }

    private int ringColor() {
        if (score < 0) return Ui.TEXT3;
        if (score >= 70) return Ui.PRIMARY;
        if (score >= 55) return Ui.WARNING;
        return Ui.DANGER;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float size = Math.min(w, h);
        float cx = w / 2f, cy = h / 2f;
        float stroke = Math.max(10 * d, size * 0.085f);
        float radius = size / 2f - stroke / 2f - 2 * d;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setPathEffect(null);
        paint.setColor(Ui.LINE);
        canvas.drawCircle(cx, cy, radius, paint);
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius);
        if (score >= 0) {
            paint.setColor(ringColor());
            canvas.drawArc(oval, -90, sweep, false, paint);
        } else {
            paint.setColor(MonetPalette.alpha(Ui.TEXT3, 0.6f));
            paint.setStrokeWidth(Math.max(2 * d, stroke * 0.25f));
            paint.setPathEffect(new DashPathEffect(new float[]{5 * d, 6 * d}, 0));
            canvas.drawArc(oval, -90, 359f, false, paint);
            paint.setPathEffect(null);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.TEXT);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (score >= 0) {
            // T12：Hero 评分放大；「今日状态」移到评分下方，与分数/等级零重叠。
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setTextSize(size * UiSpec.HERO_SCORE_RATIO);
            canvas.drawText(String.valueOf(score), cx, cy + size * 0.02f, paint);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            paint.setTextSize(Math.max(11 * sd, size * 0.085f));
            paint.setColor(Ui.TEXT2);
            canvas.drawText(grade, cx, cy + size * 0.165f, paint);
            paint.setTextSize(Math.max(9 * sd, size * 0.06f));
            paint.setColor(Ui.TEXT3);
            canvas.drawText("今日状态", cx, cy + size * 0.285f, paint);
        } else {
            paint.setTextSize(Math.max(15 * sd, size * 0.15f));
            canvas.drawText(grade, cx, cy + size * 0.02f, paint);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            paint.setTextSize(Math.max(10 * sd, size * 0.08f));
            paint.setColor(Ui.TEXT3);
            canvas.drawText("今日状态", cx, cy + size * 0.20f, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT);
    }
}