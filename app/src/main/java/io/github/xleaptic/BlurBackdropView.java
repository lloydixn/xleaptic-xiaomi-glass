package io.github.xleaptic;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

/**
 * T12 顶栏模糊：把内容区顶部一小条实时绘制到低分辨率位图，做轻量盒式模糊后再放大铺满顶栏，
 * 叠一层主题背景色薄纱；不依赖 API 31 RenderEffect，全版本可用。只读取内容视图用于绘制，不拦截触摸。
 */
final class BlurBackdropView extends View {
    private final View target;
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint scrimPaint = new Paint();
    private final Rect dst = new Rect();
    private Bitmap small;
    private int[] pixels;

    BlurBackdropView(Context c, View target) {
        super(c);
        this.target = target;
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrimPaint.setStyle(Paint.Style.FILL);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        int bw = Math.max(1, w / 9), bh = Math.max(1, h / 9);
        if (small == null || small.getWidth() != bw || small.getHeight() != bh) {
            small = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            pixels = new int[bw * bh];
        }
        Canvas bc = new Canvas(small);
        boolean glass = GlassBackground.enabled(getContext());
        bc.drawColor(glass ? 0x00000000 : Ui.BG);
        bc.save();
        bc.scale(bw / (float) w, bh / (float) h);
        bc.clipRect(0, 0, w, h);
        if (glass) drawWallpaper(bc);
        if (target != null) {
            try { target.draw(bc); }
            catch (RuntimeException ignored) { if (!glass) bc.drawColor(Ui.BG); }
        }
        bc.restore();
        small.getPixels(pixels, 0, bw, 0, 0, bw, bh);
        boxBlur(pixels, bw, bh, glass ? 4 : 2);
        small.setPixels(pixels, 0, bw, 0, 0, bw, bh);
        dst.set(0, 0, w, h);
        canvas.drawBitmap(small, null, dst, bitmapPaint);
        // 壁纸版保留模糊，并用半透明薄纱挡住滑到标题下的内容；不用不透明主题色矩形。
        scrimPaint.setColor(MonetPalette.alpha(Ui.BG, glass ? 0.58f : 0.72f));
        canvas.drawRect(0, 0, w, h, scrimPaint);
    }

    private void drawWallpaper(Canvas bc) {
        View root = getRootView();
        if (root == null) return;
        android.graphics.drawable.Drawable bg = root.getBackground();
        if (bg == null) return;
        int[] self = new int[2];
        int[] base = new int[2];
        getLocationInWindow(self);
        root.getLocationInWindow(base);
        bc.save();
        bc.translate(base[0] - self[0], base[1] - self[1]);
        android.graphics.Rect old = new android.graphics.Rect(bg.getBounds());
        bg.setBounds(0, 0, root.getWidth(), root.getHeight());
        bg.draw(bc);
        bg.setBounds(old);
        bc.restore();
    }

    private static void boxBlur(int[] px, int w, int h, int radius) {
        if (radius <= 0 || px == null || w <= 0 || h <= 0) return;
        int[] out = new int[px.length];
        for (int pass = 0; pass < 2; pass++) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int a = 0, r = 0, g = 0, b = 0, n = 0;
                    for (int dy = -radius; dy <= radius; dy++) {
                        int yy = Math.max(0, Math.min(h - 1, y + dy));
                        for (int dx = -radius; dx <= radius; dx++) {
                            int xx = Math.max(0, Math.min(w - 1, x + dx));
                            int c = px[yy * w + xx];
                            a += (c >>> 24) & 0xff;
                            r += (c >>> 16) & 0xff;
                            g += (c >>> 8) & 0xff;
                            b += c & 0xff;
                            n++;
                        }
                    }
                    out[y * w + x] = ((a / n) << 24) | ((r / n) << 16) | ((g / n) << 8) | (b / n);
                }
            }
            System.arraycopy(out, 0, px, 0, px.length);
        }
    }
}