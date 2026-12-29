package io.github.xleaptic;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;

/**
 * T12 统一圆角弹窗容器：所有 AlertDialog（六指标子页说明、身体参数、监测项目、手势编辑弹窗等）
 * 共用 28dp 圆角卡片背景与外边距；只改容器样式，不触碰任何弹窗内的业务逻辑。
 */
public final class ThemedDialog {
    private ThemedDialog() {}

    public static AlertDialog.Builder builder(Context ctx) {
        return new Builder(ctx);
    }

    public static void apply(AlertDialog dialog) {
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window != null) {
            float density = dialog.getContext().getResources().getDisplayMetrics().density;
            GradientDrawable card = new GradientDrawable();
            card.setShape(GradientDrawable.RECTANGLE);
            card.setColor(Ui.CARD);
            card.setCornerRadius(UiSpec.DIALOG_RADIUS_DP * density);
            int h = Math.round(16 * density), v = Math.round(12 * density);
            if (GlassBackground.enabled(dialog.getContext())) {
                android.graphics.drawable.Drawable glass = GlassBackground.drawable(dialog.getContext());
                window.setBackgroundDrawable(new InsetDrawable(
                        new RoundedGlassDrawable(glass, Ui.CARD, UiSpec.DIALOG_RADIUS_DP * density), h, v, h, v));
            } else {
                window.setBackgroundDrawable(new InsetDrawable(card, h, v, h, v));
            }
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        tintButtons(dialog);
    }

    /** 壁纸只画在圆角内，圆角外保持透明，避免四角露出矩形壁纸。 */
    private static final class RoundedGlassDrawable extends android.graphics.drawable.Drawable {
        private final android.graphics.drawable.Drawable glass;
        private final int veil;
        private final float radius;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final android.graphics.RectF rect = new android.graphics.RectF();

        RoundedGlassDrawable(android.graphics.drawable.Drawable glass, int veil, float radius) {
            this.glass = glass;
            this.veil = veil;
            this.radius = radius;
        }

        @Override public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            rect.set(b);
            path.reset();
            path.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(path);
            if (glass != null) {
                glass.setBounds(b);
                glass.draw(canvas);
            }
            paint.setColor(veil);
            canvas.drawRect(rect, paint);
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private static void tintButtons(AlertDialog dialog) {
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button b = dialog.getButton(which);
            if (b != null) b.setTextColor(Ui.PRIMARY);
        }
    }

    private static final class Builder extends AlertDialog.Builder {
        Builder(Context ctx) {
            super(ctx, Ui.DARK ? R.style.AppDialogDark : R.style.AppDialogLight);
        }

        @Override public AlertDialog create() {
            AlertDialog dialog = super.create();
            apply(dialog);
            dialog.setOnShowListener(d -> apply((AlertDialog) d));
            return dialog;
        }

        @Override public AlertDialog show() {
            AlertDialog dialog = super.show();
            apply(dialog);
            return dialog;
        }
    }
}