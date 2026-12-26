package io.github.xleaptic;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 已安装应用列表工具：仅读取名称/包名，用于搜索选择和作用域勾选。 */
final class InstalledApps {
    static final class Entry {
        final String pkg, label;

        Entry(String pkg, String label) {
            this.pkg = pkg;
            this.label = label == null || label.trim().isEmpty() ? pkg : label.trim();
        }
    }

    private InstalledApps() {}

    static List<Entry> launchable(Context context) {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        return query(context, intent, 0);
    }

    static List<Entry> camera(Context context) {
        return query(context, new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE),
                PackageManager.MATCH_DEFAULT_ONLY);
    }

    static List<Entry> home(Context context) {
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        return query(context, intent, 0);
    }

    static List<Entry> forScope(Context context, GestureSchemes.Scene scene) {
        LinkedHashMap<String, Entry> merged = new LinkedHashMap<>();
        for (Entry entry : launchable(context)) merged.put(entry.pkg, entry);
        if (scene == GestureSchemes.Scene.DESKTOP) {
            for (Entry entry : home(context)) merged.putIfAbsent(entry.pkg, entry);
        }
        List<Entry> list = new ArrayList<>(merged.values());
        list.sort(comparator());
        return list;
    }

    private static List<Entry> query(Context context, Intent intent, int flags) {
        PackageManager pm = context.getPackageManager();
        LinkedHashMap<String, Entry> map = new LinkedHashMap<>();
        try {
            List<ResolveInfo> results = pm.queryIntentActivities(intent, flags);
            for (ResolveInfo info : results) {
                if (info == null || info.activityInfo == null) continue;
                String pkg = info.activityInfo.packageName;
                if (pkg == null || pkg.isEmpty() || map.containsKey(pkg)) continue;
                String label;
                try {
                    label = info.loadLabel(pm).toString();
                } catch (RuntimeException e) {
                    label = pkg;
                }
                map.put(pkg, new Entry(pkg, label));
            }
        } catch (RuntimeException ignored) {}
        List<Entry> list = new ArrayList<>(map.values());
        list.sort(comparator());
        return list;
    }

    private static Comparator<Entry> comparator() {
        final Collator collator = Collator.getInstance(Locale.CHINA);
        return (a, b) -> {
            int byLabel = collator.compare(a.label, b.label);
            return byLabel != 0 ? byLabel : a.pkg.compareToIgnoreCase(b.pkg);
        };
    }
}