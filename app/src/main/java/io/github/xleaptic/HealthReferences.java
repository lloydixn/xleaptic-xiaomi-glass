package io.github.xleaptic;

import android.content.Context;

import java.util.Locale;

/**
 * 预览 leaptic-ui-yu-lan.html 中的健康基线：
 * 睡眠 NSF/AASM；BMI/健康体重 WS/T 428-2013；静息心率按年龄/性别表；HRV 按年龄常模；
 * 血氧 95–100%；体温 36.1–37.2°C；基础代谢 Mifflin-St Jeor。
 * 压力为戒指 0–100 分级，无统一医学基线，不做匹配。
 * 未填写年龄或性别时不匹配。
 */
final class HealthReferences {
    static final class Band {
        final double low, high;
        final String text;
        Band(double low, double high, String text) { this.low = low; this.high = high; this.text = text; }
    }

    private static final String[] AGE_BRACKETS = {"18–25岁", "26–35岁", "36–45岁", "46–55岁", "56–65岁", "66岁以上"};
    private static final double[][] RHR_MALE = {{54, 69}, {55, 70}, {56, 71}, {57, 71}, {57, 71}, {56, 69}};
    private static final double[][] RHR_FEMALE = {{59, 73}, {60, 73}, {60, 74}, {61, 74}, {60, 73}, {60, 72}};
    private static final double[][] HRV = {{40, 70}, {35, 60}, {30, 52}, {25, 44}, {20, 38}, {18, 32}};

    private HealthReferences() {}

    static boolean matched(Context c) {
        return UserProfile.age(c) > 0 && !UserProfile.sex(c).isEmpty();
    }

    static int ageIdx(int age) {
        if (age < 26) return 0;
        if (age < 36) return 1;
        if (age < 46) return 2;
        if (age < 56) return 3;
        if (age < 66) return 4;
        return 5;
    }

    static String profileLabel(Context c) {
        if (!matched(c)) return "";
        String sex = UserProfile.SEX_MALE.equals(UserProfile.sex(c)) ? "男性" : "女性";
        return UserProfile.age(c) + "岁 · " + sex;
    }

    static String bracket(Context c) {
        if (!matched(c)) return "";
        return AGE_BRACKETS[ageIdx(UserProfile.age(c))];
    }

    static String profileNote(Context c) {
        if (!matched(c)) return "未填写年龄或性别，暂不匹配科学参考区间。可在「我的 · 身体参数」填写。";
        return "参考区间按" + profileLabel(c) + "匹配预览中的正常成人科学参考，不是个人近几日基线。";
    }

    static Band band(Context c, String id) {
        if (!matched(c)) return null;
        int age = UserProfile.age(c);
        int i = ageIdx(age);
        boolean male = UserProfile.SEX_MALE.equals(UserProfile.sex(c));
        if (HealthMetrics.SLEEP.equals(id)) {
            double[] s = age < 18 ? new double[]{8, 10} : age < 65 ? new double[]{7, 9} : new double[]{7, 8};
            return new Band(s[0], s[1], fmt(s[0]) + "–" + fmt(s[1]) + " 小时");
        }
        if (HealthMetrics.HEART_RATE.equals(id)) {
            double[] r = male ? RHR_MALE[i] : RHR_FEMALE[i];
            return new Band(r[0], r[1], fmt(r[0]) + "–" + fmt(r[1]) + " bpm");
        }
        if (HealthMetrics.HRV.equals(id)) {
            double[] h = HRV[i];
            return new Band(h[0], h[1], fmt(h[0]) + "–" + fmt(h[1]) + " ms");
        }
        if (HealthMetrics.SPO2.equals(id)) return new Band(95, 100, "95–100%");
        if (HealthMetrics.TEMPERATURE.equals(id)) return new Band(36.1, 37.2, "36.1–37.2 °C");
        return null;
    }

    static String status(Double value, Band band) {
        if (value == null) return "无数据";
        if (band == null) return "";
        if (value < band.low) return "低于参考区";
        if (value > band.high) return "高于参考区";
        double pos = (value - band.low) / (band.high - band.low);
        if (pos < 0.34) return "参考区内偏低";
        if (pos > 0.75) return "参考区内偏高";
        return "参考区内";
    }

    static double bmi(Context c) {
        double h = UserProfile.heightCm(c) / 100.0;
        if (h <= 0) return 0;
        return UserProfile.weightKg(c) / (h * h);
    }

    static String bmiText(Context c) {
        return String.format(Locale.ROOT, "%.1f", bmi(c));
    }

    static String bmiCat(Context c) {
        double b = bmi(c);
        if (b < 18.5) return "偏瘦";
        if (b < 24) return "正常";
        if (b < 28) return "超重";
        return "肥胖";
    }

    static String healthyWeightText(Context c) {
        double h = UserProfile.heightCm(c) / 100.0;
        double lo = 18.5 * h * h, hi = 23.9 * h * h;
        return String.format(Locale.ROOT, "%.1f–%.1f kg", lo, hi);
    }

    static String bmrText(Context c) {
        int age = UserProfile.age(c);
        String sex = UserProfile.sex(c);
        if (age <= 0 || sex.isEmpty()) return "需填写年龄和性别";
        double kg = UserProfile.weightKg(c), cm = UserProfile.heightCm(c);
        double bmr = 10 * kg + 6.25 * cm - 5 * age + (UserProfile.SEX_MALE.equals(sex) ? 5 : -161);
        return Math.round(bmr) + " 千卡/天";
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
    }
}
