package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * 本地身体参数（仅保存在本机 SharedPreferences，不上传）：用于里程 / 热量的「估算」。
 * 未填写时使用默认参考值 170 cm / 65 kg，界面会明确标注「估算」及所用参数。
 */
final class UserProfile {
    static final double DEFAULT_HEIGHT_CM = 170.0, DEFAULT_WEIGHT_KG = 65.0;
    static final String SEX_MALE = "male", SEX_FEMALE = "female";
    private static final String PREFS = "profile", K_HEIGHT = "height_cm", K_WEIGHT = "weight_kg", K_AGE = "age", K_SEX = "sex";

    private UserProfile() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static double heightCm(Context c) {
        float v = prefs(c).getFloat(K_HEIGHT, (float) DEFAULT_HEIGHT_CM);
        return v < 100 || v > 230 ? DEFAULT_HEIGHT_CM : v;
    }

    static double weightKg(Context c) {
        float v = prefs(c).getFloat(K_WEIGHT, (float) DEFAULT_WEIGHT_KG);
        return v < 25 || v > 250 ? DEFAULT_WEIGHT_KG : v;
    }

    static boolean isDefault(Context c) {
        return Math.abs(heightCm(c) - DEFAULT_HEIGHT_CM) < 0.01 && Math.abs(weightKg(c) - DEFAULT_WEIGHT_KG) < 0.01;
    }

    static void set(Context c, double heightCm, double weightKg) {
        prefs(c).edit()
                .putFloat(K_HEIGHT, (float) Math.max(100, Math.min(230, heightCm)))
                .putFloat(K_WEIGHT, (float) Math.max(25, Math.min(250, weightKg)))
                .apply();
    }

    static String label(Context c) {
        return String.format(Locale.ROOT, "身高 %.0f cm · 体重 %.0f kg%s", heightCm(c), weightKg(c),
                isDefault(c) ? "（默认参考值）" : "");
    }

    /** 年龄，未填写为 0。仅本机。 */
    static int age(Context c) {
        int v = prefs(c).getInt(K_AGE, 0);
        return v < 1 || v > 120 ? 0 : v;
    }

    /** male / female / 空（未填写）。仅本机。 */
    static String sex(Context c) {
        String v = prefs(c).getString(K_SEX, "");
        if (SEX_MALE.equals(v) || SEX_FEMALE.equals(v)) return v;
        return "";
    }

    static void setDemographics(Context c, int age, String sex) {
        android.content.SharedPreferences.Editor e = prefs(c).edit();
        if (age < 1 || age > 120) e.remove(K_AGE); else e.putInt(K_AGE, age);
        if (SEX_MALE.equals(sex) || SEX_FEMALE.equals(sex)) e.putString(K_SEX, sex); else e.remove(K_SEX);
        e.apply();
    }

    static String demographicsLabel(Context c) {
        int a = age(c);
        String s = sex(c);
        String ageText = a <= 0 ? "年龄未填" : a + " 岁";
        String sexText = SEX_MALE.equals(s) ? "男" : SEX_FEMALE.equals(s) ? "女" : "性别未填";
        return ageText + " · " + sexText;
    }
}
