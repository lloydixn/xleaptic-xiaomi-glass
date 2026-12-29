package io.github.xleaptic;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** 自定义背景图，以及透过半透明卡片看到的模糊背景。仅在 FeatureFlags.GLASS 为 true 时启用。 */
final class GlassBackground {
    private static final String PREFS = "appearance";
    private static final String KEY_ON = "glass_background";
    private static final String KEY_BLUR = "glass_card_blur";
    private static final String KEY_STRENGTH = "glass_blur_strength";

    private GlassBackground() {}

    static boolean compiledIn() { return FeatureFlags.GLASS; }

    static File imageFile(Context c) { return new File(c.getFilesDir(), "glass_background.img"); }

    static boolean enabled(Context c) {
        return compiledIn() && c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, false)
                && imageFile(c).isFile();
    }

    static int blurStrength(Context c) {
        int v = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_STRENGTH, -1);
        if (v < 0) {
            boolean on = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_BLUR, true);
            v = on ? 60 : 0;
        }
        return Math.max(0, Math.min(100, v));
    }

    static void setBlurStrength(Context c, int value) {
        int v = Math.max(0, Math.min(100, value));
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_STRENGTH, v)
                .putBoolean(KEY_BLUR, v > 0)
                .apply();
    }

    static boolean blurCards(Context c) {
        return enabled(c) && blurStrength(c) > 0;
    }

    static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply();
    }

    static void setBlurCards(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_BLUR, on).apply();
    }

    static boolean importImage(Context c, Uri uri) {
        if (!compiledIn() || uri == null) return false;
        File dest = imageFile(c);
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(dest)) {
            if (in == null) return false;
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 12L * 1024 * 1024) return false;
                out.write(buf, 0, n);
            }
        } catch (Exception e) {
            return false;
        }
        Bitmap probe = decode(dest, 64);
        if (probe == null) {
            dest.delete();
            return false;
        }
        probe.recycle();
        setEnabled(c, true);
        return true;
    }

    static void clear(Context c) {
        imageFile(c).delete();
        setEnabled(c, false);
    }

    static void applyCardAlpha(Context c) {
        if (!enabled(c)) return;
        float strength = blurStrength(c) / 100f;
        float card = 0.90f - 0.28f * strength;
        Ui.CARD = MonetPalette.alpha(Ui.CARD, card);
        Ui.CARD2 = MonetPalette.alpha(Ui.CARD2, Math.min(0.92f, card + 0.08f));
    }

    static void applyPageBackground(android.view.View root, Context c) {
        if (root == null) return;
        Drawable glass = drawable(c);
        if (glass != null) root.setBackground(glass);
    }

    static Drawable drawable(Context c) {
        if (!enabled(c)) return null;
        Bitmap src = decode(imageFile(c), 1080);
        if (src == null) return null;
        if (blurCards(c)) src = blur(src, blurStrength(c));
        return new CoverDrawable(src, MonetPalette.alpha(Ui.BG, 0.28f));
    }

    private static Bitmap decode(File file, int maxSide) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int side = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (side / sample > maxSide) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = Math.max(1, sample);
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    private static Bitmap blur(Bitmap src, int strength) {
        int div = 4 + Math.round(12 * (Math.max(0, Math.min(100, strength)) / 100f));
        int w = Math.max(1, src.getWidth() / div);
        int h = Math.max(1, src.getHeight() / div);
        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        int[] out = new int[px.length];
        int radius = 1 + Math.round(5 * (Math.max(0, Math.min(100, strength)) / 100f));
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
        small.setPixels(px, 0, w, 0, 0, w, h);
        return small;
    }

    private static final class CoverDrawable extends Drawable {
        private final Bitmap bitmap;
        private final int veil;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();
        private final Rect dst = new Rect();

        CoverDrawable(Bitmap bitmap, int veil) {
            this.bitmap = bitmap;
            this.veil = veil;
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (bitmap == null || b.width() <= 0 || b.height() <= 0) return;
            float scale = Math.max(b.width() / (float) bitmap.getWidth(), b.height() / (float) bitmap.getHeight());
            int sw = Math.max(1, Math.round(b.width() / scale));
            int sh = Math.max(1, Math.round(b.height() / scale));
            int left = Math.max(0, (bitmap.getWidth() - sw) / 2);
            int top = Math.max(0, (bitmap.getHeight() - sh) / 2);
            src.set(left, top, Math.min(bitmap.getWidth(), left + sw), Math.min(bitmap.getHeight(), top + sh));
            dst.set(b);
            canvas.drawBitmap(bitmap, src, dst, paint);
            canvas.drawColor(veil);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
