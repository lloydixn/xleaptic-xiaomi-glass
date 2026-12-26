package io.github.xleaptic;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 用户自定义的三个日常方案作用域（音乐 / 短视频 / 桌面）；未自定义时沿用内置识别名单。 */
final class SchemeScope {
    private static final String PREFS = "scheme_scope";
    private static volatile String cachedHomePackage;
    private SchemeScope() {}

    /** 一次手势只读取一次 SharedPreferences 的作用域匹配快照，避免路由阶段重复查询。 */
    static final class Match {
        final boolean desktop, music, video;
        Match(boolean desktop, boolean music, boolean video) {
            this.desktop = desktop; this.music = music; this.video = video;
        }
    }

    static Match match(Context context, String pkg) {
        if (context == null || pkg == null || pkg.isEmpty()) return new Match(false, false, false);
        String p = pkg.toLowerCase(Locale.ROOT);
        return new Match(matchLower(context, GestureSchemes.Scene.DESKTOP, p),
                matchLower(context, GestureSchemes.Scene.MUSIC, p),
                matchLower(context, GestureSchemes.Scene.SHORT_VIDEO, p));
    }

    private static boolean matchLower(Context context, GestureSchemes.Scene scene, String lowerPkg) {
        Set<String> stored = prefs(context).getStringSet(key(scene), null);
        if (stored != null) return stored.contains(lowerPkg);
        return matchesDefault(context, scene, lowerPkg);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String key(GestureSchemes.Scene scene) {
        return scene == null ? "" : scene.id;
    }

    static boolean isCustomized(Context context, GestureSchemes.Scene scene) {
        return scene != null && prefs(context).contains(key(scene));
    }

    static Set<String> custom(Context context, GestureSchemes.Scene scene) {
        Set<String> stored = prefs(context).getStringSet(key(scene), Collections.emptySet());
        Set<String> result = new HashSet<>();
        for (String pkg : stored) if (pkg != null) result.add(pkg.toLowerCase(Locale.ROOT));
        return result;
    }

    static void set(Context context, GestureSchemes.Scene scene, Set<String> packages) {
        if (scene == null) return;
        Set<String> normalized = new HashSet<>();
        for (String pkg : packages) if (pkg != null && !pkg.isEmpty()) normalized.add(pkg.toLowerCase(Locale.ROOT));
        prefs(context).edit().putStringSet(key(scene), normalized).apply();
    }

    static void reset(Context context, GestureSchemes.Scene scene) {
        if (scene != null) prefs(context).edit().remove(key(scene)).apply();
    }

    private static String defaultHomePackage(Context context) {
        String cached = cachedHomePackage;
        if (cached != null) return cached;
        String resolved = "";
        try {
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            ResolveInfo info = context.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
            if (info != null && info.activityInfo != null && info.activityInfo.packageName != null) {
                resolved = info.activityInfo.packageName;
            }
        } catch (RuntimeException ignored) {}
        cachedHomePackage = resolved;
        return resolved;
    }

    private static boolean isDefaultHome(Context context, String pkg) {
        String home = defaultHomePackage(context);
        return !home.isEmpty() && home.equalsIgnoreCase(pkg);
    }

    /** 判断前台包名是否属于指定方案的生效作用域；用户自定义后优先使用用户名单。 */
    static boolean matches(Context context, GestureSchemes.Scene scene, String pkg) {
        if (context == null || scene == null || pkg == null) return false;
        return matchLower(context, scene, pkg.toLowerCase(Locale.ROOT));
    }

    private static boolean matchesDefault(Context context, GestureSchemes.Scene scene, String pkg) {
        if (context == null || scene == null || pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        switch (scene) {
            case MUSIC: return MediaState.isMusicPackage(p);
            case SHORT_VIDEO: return MediaState.isShortVideoPackage(p);
            case DESKTOP: return MediaState.isLauncherPackage(p) || isDefaultHome(context, p);
            default: return false;
        }
    }

    /** 首次进入作用域编辑页时：未自定义则把内置识别命中的已安装 App 作为默认勾选。 */
    static Set<String> effectiveForUi(Context context, GestureSchemes.Scene scene, List<InstalledApps.Entry> apps) {
        if (scene == null) return new HashSet<>();
        if (isCustomized(context, scene)) {
            Set<String> selected = new HashSet<>();
            selected.addAll(custom(context, scene));
            return selected;
        }
        return defaultMatches(context, scene, apps);
    }

    /** 不受用户自定义影响的内置默认名单。 */
    static Set<String> defaultMatches(Context context, GestureSchemes.Scene scene, List<InstalledApps.Entry> apps) {
        Set<String> selected = new HashSet<>();
        if (scene == null || apps == null) return selected;
        for (InstalledApps.Entry app : apps) {
            if (matchesDefault(context, scene, app.pkg)) selected.add(app.pkg.toLowerCase(Locale.ROOT));
        }
        return selected;
    }

    static String summary(Context context, GestureSchemes.Scene scene) {
        if (scene == null) return "";
        if (isCustomized(context, scene)) return "已自定义 " + custom(context, scene).size() + " 个应用";
        switch (scene) {
            case MUSIC: return "默认：内置音乐 App 识别";
            case SHORT_VIDEO: return "默认：内置短视频/信息流识别";
            case DESKTOP: return "默认：系统桌面";
            default: return "";
        }
    }
}