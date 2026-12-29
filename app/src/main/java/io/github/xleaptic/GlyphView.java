package io.github.xleaptic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Code-drawn vector icons (24×24 grid, stroke style). No image assets are bundled. */
final class GlyphView extends View {
    private final String glyph;
    private int color;
    private final float sizeDp;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    GlyphView(Context c, String glyph, int color, float sizeDp) {
        super(c);
        this.glyph = glyph;
        this.color = color;
        this.sizeDp = sizeDp;
        setContentDescription(null);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int px = Math.round(sizeDp * getResources().getDisplayMetrics().density);
        setMeasuredDimension(px, px);
    }

    void setColor(int color) {
        if (this.color != color) {
            this.color = color;
            invalidate();
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        float s = Math.min(getWidth(), getHeight()) / 24f;
        canvas.save();
        canvas.translate((getWidth() - 24f * s) / 2f, (getHeight() - 24f * s) / 2f);
        canvas.scale(s, s);
        draw(canvas, glyph, paint, color);
        canvas.restore();
    }

    static void draw(Canvas c, String name, Paint p, int color) {
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(UiSpec.ICON_STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        Path path = new Path();
        switch (name == null ? "" : name) {
            case "heart":
                path.moveTo(12, 20.3f);
                path.cubicTo(5.2f, 15.9f, 2.6f, 12.6f, 2.6f, 8.8f);
                path.cubicTo(2.6f, 6.1f, 4.7f, 4.1f, 7.3f, 4.1f);
                path.cubicTo(9.2f, 4.1f, 11, 5.2f, 12, 6.9f);
                path.cubicTo(13, 5.2f, 14.8f, 4.1f, 16.7f, 4.1f);
                path.cubicTo(19.3f, 4.1f, 21.4f, 6.1f, 21.4f, 8.8f);
                path.cubicTo(21.4f, 12.6f, 18.8f, 15.9f, 12, 20.3f);
                path.close();
                c.drawPath(path, p);
                break;
            case "pulse":
                path.moveTo(2, 12.5f); path.lineTo(7.5f, 12.5f); path.lineTo(9.8f, 7.2f);
                path.lineTo(12.8f, 17.2f); path.lineTo(15.2f, 12.5f); path.lineTo(22, 12.5f);
                c.drawPath(path, p);
                break;
            case "drop":
                path.moveTo(12, 3.2f);
                path.cubicTo(12, 3.2f, 5.6f, 10.2f, 5.6f, 14.4f);
                path.arcTo(new RectF(5.6f, 8, 18.4f, 20.8f), 180, 180);
                path.cubicTo(18.4f, 10.2f, 12, 3.2f, 12, 3.2f);
                path.close();
                c.drawPath(path, p);
                break;
            case "gauge":
                c.drawArc(new RectF(3.2f, 5, 20.8f, 22.6f), 200, 140, false, p);
                c.drawLine(12, 16.2f, 16.6f, 10.6f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 16.2f, 1.5f, p);
                break;
            case "temp":
                p.setStyle(Paint.Style.FILL);
                c.drawRoundRect(10.3f, 4.2f, 13.7f, 16.6f, 1.7f, 1.7f, p);
                c.drawCircle(12, 17.6f, 3.4f, p);
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(15.2f, 7, 17.4f, 7, p);
                c.drawLine(15.2f, 10.2f, 16.8f, 10.2f, p);
                break;
            case "moon":
                path.setFillType(Path.FillType.EVEN_ODD);
                path.addCircle(12, 12, 8.6f, Path.Direction.CW);
                path.addCircle(16.4f, 8.8f, 7.6f, Path.Direction.CCW);
                p.setStyle(Paint.Style.FILL);
                c.drawPath(path, p);
                break;
            case "mood":
                c.drawCircle(12, 12, 8.6f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(8.8f, 10, 1.15f, p);
                c.drawCircle(15.2f, 10, 1.15f, p);
                p.setStyle(Paint.Style.STROKE);
                c.drawArc(new RectF(7.6f, 9.6f, 16.4f, 17.4f), 25, 130, false, p);
                break;
            case "cycle":
                c.drawArc(new RectF(4.2f, 4.2f, 19.8f, 19.8f), -70, 300, false, p);
                path.moveTo(14.2f, 3.2f); path.lineTo(18.8f, 5.4f); path.lineTo(15.6f, 9.2f);
                c.drawPath(path, p);
                break;
            case "sport":
                p.setStyle(Paint.Style.FILL);
                path.moveTo(13.4f, 2.4f); path.lineTo(5.2f, 13.6f); path.lineTo(10.9f, 13.6f);
                path.lineTo(10, 21.6f); path.lineTo(18.8f, 10); path.lineTo(13.1f, 10); path.close();
                c.drawPath(path, p);
                break;
            case "steps":
                p.setStyle(Paint.Style.FILL);
                c.drawOval(new RectF(4.8f, 4.2f, 9.6f, 13.4f), p);
                c.drawOval(new RectF(13.6f, 10.2f, 18.4f, 19.4f), p);
                c.drawCircle(6.2f, 15.6f, 1.5f, p);
                c.drawCircle(16.4f, 21f, 1.4f, p);
                break;
            case "distance":
                path.moveTo(12, 21);
                path.cubicTo(12, 21, 5.2f, 14.6f, 5.2f, 9.6f);
                path.arcTo(new RectF(5.2f, 2.8f, 18.8f, 16.4f), 180, 180);
                path.cubicTo(18.8f, 14.6f, 12, 21, 12, 21);
                c.drawPath(path, p);
                c.drawCircle(12, 9.6f, 2.4f, p);
                break;
            case "calories":
                path.moveTo(12, 21);
                path.cubicTo(7, 21, 4.6f, 17.6f, 4.6f, 14.1f);
                path.cubicTo(4.6f, 10.2f, 7.6f, 8.6f, 8.6f, 5);
                path.cubicTo(10.6f, 6.6f, 11.1f, 8.6f, 11.1f, 10.6f);
                path.cubicTo(12.6f, 9.1f, 13.6f, 6.6f, 13.6f, 4);
                path.cubicTo(17, 6.6f, 19.4f, 10.1f, 19.4f, 14.1f);
                path.cubicTo(19.4f, 17.6f, 17, 21, 12, 21);
                path.close();
                c.drawPath(path, p);
                break;
            case "sync":
                c.drawArc(new RectF(4, 4, 20, 20), -60, 250, false, p);
                c.drawArc(new RectF(4, 4, 20, 20), 120, 250, false, p);
                path.moveTo(14.5f, 3.5f); path.lineTo(18.2f, 5.8f); path.lineTo(14.8f, 9);
                c.drawPath(path, p);
                path.moveTo(9.5f, 20.5f); path.lineTo(5.8f, 18.2f); path.lineTo(9.2f, 15);
                c.drawPath(path, p);
                break;
            case "chevron_right":
                path.moveTo(9, 5.5f); path.lineTo(15.5f, 12); path.lineTo(9, 18.5f);
                c.drawPath(path, p);
                break;
            case "chevron_left":
            case "back":
                path.moveTo(15, 5.5f); path.lineTo(8.5f, 12); path.lineTo(15, 18.5f);
                c.drawPath(path, p);
                break;
            case "person":
                c.drawCircle(12, 8, 3.9f, p);
                path.moveTo(4.5f, 20.2f);
                path.cubicTo(4.5f, 16, 8, 13.5f, 12, 13.5f);
                path.cubicTo(16, 13.5f, 19.5f, 16, 19.5f, 20.2f);
                c.drawPath(path, p);
                break;
            case "gesture":
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 2.2f, p);
                p.setStyle(Paint.Style.STROKE);
                c.drawArc(new RectF(6.2f, 6.2f, 17.8f, 17.8f), -55, 110, false, p);
                c.drawArc(new RectF(6.2f, 6.2f, 17.8f, 17.8f), 125, 110, false, p);
                c.drawArc(new RectF(2.2f, 2.2f, 21.8f, 21.8f), -45, 90, false, p);
                c.drawArc(new RectF(2.2f, 2.2f, 21.8f, 21.8f), 135, 90, false, p);
                break;
            case "palette":
                c.drawCircle(12, 12, 8.6f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(8.4f, 10.4f, 1.5f, p);
                c.drawCircle(12, 7.6f, 1.5f, p);
                c.drawCircle(15.6f, 10.4f, 1.5f, p);
                c.drawCircle(10.2f, 15.6f, 1.5f, p);
                break;
            case "phone":
                c.drawRoundRect(7, 2.6f, 17, 21.4f, 2.4f, 2.4f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 18.4f, 1, p);
                break;
            case "bluetooth":
                path.moveTo(7, 7.5f); path.lineTo(17, 16.5f); path.lineTo(12, 21); path.lineTo(12, 3);
                path.lineTo(17, 7.5f); path.lineTo(7, 16.5f);
                c.drawPath(path, p);
                break;
            case "info":
                c.drawCircle(12, 12, 8.6f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 8, 1.15f, p);
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(12, 11, 12, 16.6f, p);
                break;
            case "export":
                c.drawLine(12, 15, 12, 4, p);
                path.moveTo(7.6f, 8.4f); path.lineTo(12, 4); path.lineTo(16.4f, 8.4f);
                c.drawPath(path, p);
                path.reset(); path.moveTo(4.6f, 14); path.lineTo(4.6f, 19.4f); path.lineTo(19.4f, 19.4f); path.lineTo(19.4f, 14);
                c.drawPath(path, p);
                break;
            case "edit":
                path.moveTo(4.6f, 19.4f); path.lineTo(5.6f, 15); path.lineTo(15.8f, 4.6f);
                path.lineTo(19.4f, 8.2f); path.lineTo(9.2f, 18.4f); path.close();
                c.drawPath(path, p);
                break;
            case "gear":
                c.drawCircle(12, 12, 3.2f, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    c.drawLine(12 + (float) (Math.cos(a) * 5.4), 12 + (float) (Math.sin(a) * 5.4),
                            12 + (float) (Math.cos(a) * 8.4), 12 + (float) (Math.sin(a) * 8.4), p);
                }
                break;
            case "shield":
                path.moveTo(12, 21);
                path.cubicTo(6, 18.6f, 4.5f, 14.6f, 4.5f, 6.6f);
                path.cubicTo(8.5f, 6.6f, 10.5f, 5.6f, 12, 4);
                path.cubicTo(13.5f, 5.6f, 15.5f, 6.6f, 19.5f, 6.6f);
                path.cubicTo(19.5f, 14.6f, 18, 18.6f, 12, 21);
                path.close();
                c.drawPath(path, p);
                path.reset(); path.moveTo(8.6f, 12); path.lineTo(11.2f, 14.8f); path.lineTo(15.6f, 9.6f);
                c.drawPath(path, p);
                break;
            case "check":
                path.moveTo(5, 12.6f); path.lineTo(10, 17.4f); path.lineTo(19, 7);
                c.drawPath(path, p);
                break;
            case "sun":
                c.drawCircle(12, 12, 4, p);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4;
                    c.drawLine(12 + (float) (Math.cos(a) * 6.6), 12 + (float) (Math.sin(a) * 6.6),
                            12 + (float) (Math.cos(a) * 9), 12 + (float) (Math.sin(a) * 9), p);
                }
                break;
            case "close":
                c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, p);
                c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, p);
                break;
            case "plus":
                c.drawLine(12, 5, 12, 19, p);
                c.drawLine(5, 12, 19, 12, p);
                break;
            default:
                c.drawCircle(12, 12, 8, p);
        }
    }
}