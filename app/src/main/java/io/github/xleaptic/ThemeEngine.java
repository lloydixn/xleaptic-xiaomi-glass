package io.github.xleaptic;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;

import java.util.WeakHashMap;

/**
 * Persisted appearance settings (style / mode / palette) → resolves {@link AppTheme}, pushes roles
 * into {@link Ui} and updates system bar icon contrast. No androidx dependency: Activities are
 * recreated when the resolved theme changes (or when the system switches dark mode).
 */
public final class ThemeEngine {
    private static final String PREFS = "appearance";
    private static final String KEY_STYLE = "style", KEY_MODE = "mode", KEY_PALETTE = "palette";
    private static final WeakHashMap<Activity, String> APPLIED = new WeakHashMap<>();
    private static int cachedMonetSeed;

    private ThemeEngine() {}

    /** Dialog theme resource for the active dark/light mode (also usable from subpackages). */
    public static int dialogStyle(android.content.Context c) {
        return current(c).dark ? R.style.AppDialogDark : R.style.AppDialogLight;
    }

    private static android.content.SharedPreferences prefs(android.content.Context c) {
        return c.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE);
    }

    static String style(android.content.Context c) {
        String v = prefs(c).getString(KEY_STYLE, AppTheme.MIUIX);
        return AppTheme.APPLE.equals(v) ? AppTheme.APPLE : AppTheme.MIUIX;
    }

    static String mode(android.content.Context c) {
        String v = prefs(c).getString(KEY_MODE, AppTheme.MODE_SYSTEM);
        return AppTheme.MODE_DARK.equals(v) || AppTheme.MODE_LIGHT.equals(v) ? v : AppTheme.MODE_SYSTEM;
    }

    static String palette(android.content.Context c) {
        String v = prefs(c).getString(KEY_PALETTE, AppTheme.PALETTE_MONET);
        if (AppTheme.PALETTE_MONET.equals(v) || v == null) return AppTheme.PALETTE_MONET;
        return AppTheme.presetSeed(v) == 0 ? AppTheme.PALETTE_MONET : v;
    }

    static void setStyle(android.content.Context c, String style) {
        prefs(c).edit().putString(KEY_STYLE, AppTheme.APPLE.equals(style) ? AppTheme.APPLE : AppTheme.MIUIX).apply();
    }

    static void setMode(android.content.Context c, String mode) {
        String m = AppTheme.MODE_DARK.equals(mode) || AppTheme.MODE_LIGHT.equals(mode) ? mode : AppTheme.MODE_SYSTEM;
        prefs(c).edit().putString(KEY_MODE, m).apply();
    }

    static void setPalette(android.content.Context c, String palette) {
        String p = palette == null ? AppTheme.PALETTE_MONET : palette;
        if (!AppTheme.PALETTE_MONET.equals(p) && AppTheme.presetSeed(p) == 0) p = AppTheme.PALETTE_MONET;
        prefs(c).edit().putString(KEY_PALETTE, p).apply();
    }

    static boolean systemDark(android.content.Context c) {
        return (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * Monet seed: API 31+ system accent palette (wallpaper Monet) → API 27+ wallpaper primary
     * colour → warm-orange default seed when neither is available.
     */
    static int monetSeed(android.content.Context c) {
        int cached = cachedMonetSeed;
        if (cached != 0) return cached;
        int resolved = resolveMonetSeed(c);
        cachedMonetSeed = resolved;
        return resolved;
    }

    private static int resolveMonetSeed(android.content.Context c) {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                int color = c.getResources().getColor(android.R.color.system_accent1_500, null);
                if (Color.alpha(color) == 255 && (color & 0xffffff) != 0) return color | 0xff000000;
            } catch (RuntimeException ignored) {}
        }
        try {
            android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(c);
            if (wm != null) {
                android.app.WallpaperColors colors = wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM);
                if (colors != null && colors.getPrimaryColor() != null) {
                    int color = colors.getPrimaryColor().toArgb();
                    if (Color.alpha(color) == 255 && (color & 0xffffff) != 0) return color;
                }
            }
        } catch (RuntimeException | LinkageError ignored) {}
        return AppTheme.DEFAULT_SEED;
    }

    static String monetSourceLabel(android.content.Context c) {
        if (Build.VERSION.SDK_INT >= 31) return "系统调色板（壁纸 Monet）";
        if (Build.VERSION.SDK_INT >= 27) return "壁纸主色";
        return "默认暖橙色";
    }

    static AppTheme current(android.content.Context c) {
        String palette = palette(c);
        int seed = AppTheme.PALETTE_MONET.equals(palette) ? monetSeed(c) : 0;
        return AppTheme.resolve(style(c), mode(c), palette, systemDark(c), seed, "Monet 壁纸取色");
    }

    /** Resolves the theme, updates Ui roles and system bar appearance. Call first in Activity.onCreate. */
    static AppTheme apply(Activity activity) {
        AppTheme theme = current(activity);
        Ui.setTheme(theme);
        GlassBackground.applyCardAlpha(activity);
        APPLIED.put(activity, theme.key());
        Window window = activity.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(theme.bg));
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        View decor = window.getDecorView();
        if (theme.dark) decor.setSystemUiVisibility(decor.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        else decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(theme.dark ? 0 : mask, mask);
            }
        }
        return theme;
    }

    /** Recreates the Activity when the resolved theme changed since it was built. Call from onResume. */
    static boolean ensure(Activity activity) {
        String applied = APPLIED.get(activity);
        if (applied != null && !applied.equals(current(activity).key())) {
            activity.recreate();
            return true;
        }
        return false;
    }
}