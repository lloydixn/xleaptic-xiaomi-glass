package io.github.xleaptic;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/**
 * 手势页仅外观：方案 A/C 时按预览色板改背景、卡片和强调色。
 * 不改点击、开关、识别、映射或设置逻辑。主方案保持手势页原有外观。
 */
final class GestureSchemeAppearance {
    private GestureSchemeAppearance() {}

    static void apply(Context context, View root) {
        if (context == null || root == null) return;
        String scheme = UiScheme.get(context);
        if (!UiScheme.A.equals(scheme) && !UiScheme.C.equals(scheme)) return;
        boolean a = UiScheme.A.equals(scheme);
        boolean dark = Ui.DARK;
        int bg = dark ? (a ? 0xff101614 : 0xff121318) : (a ? 0xfff3f5f1 : 0xfff2f3f7);
        int card = dark ? (a ? 0xff1a221e : 0xff1c1e26) : 0xffffffff;
        int accent = a ? 0xff0f766e : 0xffff6900;
        int radius = a ? 24 : 20;
        root.setBackgroundColor(bg);
        tint(root, card, accent, radius, context);
    }

    private static void tint(View view, int card, int accent, int radiusDp, Context context) {
        recolorDrawable(view.getBackground(), card, accent, radiusDp, context);
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            int c = tv.getCurrentTextColor();
            if (c == Ui.PRIMARY) tv.setTextColor(accent);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                tint(group.getChildAt(i), card, accent, radiusDp, context);
            }
        }
    }

    private static void recolorDrawable(Drawable drawable, int card, int accent, int radiusDp, Context context) {
        if (drawable == null) return;
        if (drawable instanceof RippleDrawable) {
            RippleDrawable ripple = (RippleDrawable) drawable;
            for (int i = 0; i < ripple.getNumberOfLayers(); i++) {
                recolorDrawable(ripple.getDrawable(i), card, accent, radiusDp, context);
            }
            return;
        }
        if (!(drawable instanceof GradientDrawable)) return;
        GradientDrawable shape = (GradientDrawable) drawable.mutate();
        shape.setCornerRadius(radiusDp * context.getResources().getDisplayMetrics().density);
        ColorStateList colors = shape.getColor();
        if (colors == null) return;
        int c = colors.getDefaultColor();
        if (c == Ui.CARD || c == Ui.CARD2) shape.setColor(card);
        else if (c == Ui.PRIMARY) shape.setColor(accent);
        else if (c == Ui.PRIMARY_CONTAINER) shape.setColor(MonetPalette.alpha(accent, Ui.DARK ? 0.28f : 0.14f));
    }
}
