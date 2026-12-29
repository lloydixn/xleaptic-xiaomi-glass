package io.github.xleaptic;

/**
 * Pure-Java tonal palette generator inspired by Material Color Utilities (Monet).
 * It converts a seed colour to CIELAB (D65) and produces tones at a target L* with the seed's
 * hue and a scaled chroma, clipped into the sRGB gamut. No Android or third-party imports, so the
 * exact same code produces the preview tokens offline and the runtime palette on device.
 */
final class MonetPalette {
    private MonetPalette() {}

    // sRGB (D65) <-> XYZ matrices (IEC 61966-2-1 reference).
    private static final double[][] RGB_TO_XYZ = {
            {0.4124564, 0.3575761, 0.1804375},
            {0.2126729, 0.7151522, 0.0721750},
            {0.0193339, 0.1191920, 0.9503041}
    };
    private static final double[][] XYZ_TO_RGB = {
            { 3.2404542, -1.5371385, -0.4985314},
            {-0.9692660,  1.8760108,  0.0415560},
            { 0.0556434, -0.2040259,  1.0572252}
    };
    private static final double XN = 0.95047, YN = 1.0, ZN = 1.08883;
    private static final double EPS = 216.0 / 24389.0, KAPPA = 24389.0 / 27.0;

    static int parse(String hex) {
        String s = hex == null ? "" : hex.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.startsWith("0x") || s.startsWith("0X")) s = s.substring(2);
        try {
            return 0xff000000 | (int) Long.parseLong(s, 16);
        } catch (NumberFormatException e) {
            return 0xff000000;
        }
    }

    static String hex(int color) {
        return String.format("#%06X", color & 0xffffff);
    }

    static int alpha(int color, double a) {
        int v = (int) Math.round(Math.max(0, Math.min(1, a)) * 255);
        return (v << 24) | (color & 0xffffff);
    }

    /** Blends {@code fg} over opaque {@code bg}: alpha 0 = bg, 1 = fg. */
    static int blend(int fg, int bg, double alpha) {
        double a = Math.max(0, Math.min(1, alpha));
        int r = (int) Math.round(((fg >> 16) & 0xff) * a + ((bg >> 16) & 0xff) * (1 - a));
        int g = (int) Math.round(((fg >> 8) & 0xff) * a + ((bg >> 8) & 0xff) * (1 - a));
        int b = (int) Math.round((fg & 0xff) * a + (bg & 0xff) * (1 - a));
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    /** Returns an opaque colour at CIE L* = {@code tone} (0..100) that keeps the seed hue. */
    static int tone(int seed, double tone, double chromaScale) {
        double[] lab = rgbToLab(seed);
        double seedC = Math.hypot(lab[1], lab[2]);
        double hue = Math.atan2(lab[2], lab[1]);
        double targetC = seedC * Math.max(0, chromaScale);
        double L = Math.max(0, Math.min(100, tone));
        double lo = 0, hi = targetC;
        for (int i = 0; i < 18; i++) {
            double mid = (lo + hi) / 2;
            if (inGamut(L, mid * Math.cos(hue), mid * Math.sin(hue))) lo = mid;
            else hi = mid;
        }
        return labToRgb(L, lo * Math.cos(hue), lo * Math.sin(hue));
    }

    private static boolean inGamut(double L, double a, double b) {
        double[] lin = labToLinear(L, a, b);
        for (double v : lin) if (v < -0.002 || v > 1.002) return false;
        return true;
    }

    private static double[] labToLinear(double L, double a, double b) {
        double fy = (L + 16) / 116.0;
        double fx = fy + a / 500.0;
        double fz = fy - b / 200.0;
        double x = XN * finv(fx), y = YN * finv(fy), z = ZN * finv(fz);
        double[] lin = new double[3];
        for (int i = 0; i < 3; i++) lin[i] = XYZ_TO_RGB[i][0] * x + XYZ_TO_RGB[i][1] * y + XYZ_TO_RGB[i][2] * z;
        return lin;
    }

    private static double finv(double t) {
        double t3 = t * t * t;
        return t3 > EPS ? t3 : (116.0 * t - 16.0) / KAPPA;
    }

    private static int labToRgb(double L, double a, double b) {
        double[] lin = labToLinear(L, a, b);
        int r = to8(lin[0]), g = to8(lin[1]), bl = to8(lin[2]);
        return 0xff000000 | (r << 16) | (g << 8) | bl;
    }

    private static int to8(double linear) {
        double v = Math.max(0, Math.min(1, linear));
        double s = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return (int) Math.round(Math.max(0, Math.min(1, s)) * 255);
    }

    static double[] rgbToLab(int color) {
        double r = toLinear((color >> 16) & 0xff), g = toLinear((color >> 8) & 0xff), b = toLinear(color & 0xff);
        double x = RGB_TO_XYZ[0][0] * r + RGB_TO_XYZ[0][1] * g + RGB_TO_XYZ[0][2] * b;
        double y = RGB_TO_XYZ[1][0] * r + RGB_TO_XYZ[1][1] * g + RGB_TO_XYZ[1][2] * b;
        double z = RGB_TO_XYZ[2][0] * r + RGB_TO_XYZ[2][1] * g + RGB_TO_XYZ[2][2] * b;
        double fx = f(x / XN), fy = f(y / YN), fz = f(z / ZN);
        return new double[]{116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)};
    }

    /** Perceived lightness L* of an opaque colour (0..100). */
    static double lightness(int color) {
        return rgbToLab(color)[0];
    }

    private static double toLinear(int channel) {
        double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double f(double t) {
        return t > EPS ? Math.cbrt(t) : (KAPPA * t + 16) / 116.0;
    }

    /** WCAG 2.x relative luminance. */
    static double luminance(int color) {
        double r = toLinear((color >> 16) & 0xff), g = toLinear((color >> 8) & 0xff), b = toLinear(color & 0xff);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    /** WCAG 2.x contrast ratio between two opaque colours (1..21). */
    static double contrast(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        double hi = Math.max(la, lb), lo = Math.min(la, lb);
        return (hi + 0.05) / (lo + 0.05);
    }
}