package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 健康首页 UI 方案：主（当前界面，默认）/ A 今日状态 / C 摘要卡片。
 * 只影响健康首页的内容排布和「我的」页在 A/C 下的紧凑戒指信息，不改手势页。
 */
final class UiScheme {
    static final String MAIN = "main", A = "a", C = "c";
    private static final String PREFS = "appearance", KEY = "ui_scheme";

    private UiScheme() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String get(Context c) {
        String v = prefs(c).getString(KEY, MAIN);
        if (A.equals(v) || C.equals(v)) return v;
        return MAIN;
    }

    static void set(Context c, String scheme) {
        String v = A.equals(scheme) || C.equals(scheme) ? scheme : MAIN;
        prefs(c).edit().putString(KEY, v).apply();
    }

    static boolean alternate(Context c) {
        String v = get(c);
        return A.equals(v) || C.equals(v);
    }

    static String label(String scheme) {
        if (A.equals(scheme)) return "A 今日状态";
        if (C.equals(scheme)) return "C 摘要卡片";
        return "当前主界面";
    }
}
