package io.github.xleaptic;

/**
 * 健康模块专用语义色令牌（v0.7）。界面与图表只引用语义名，不直接写色值；
 * 浅色 / 深色通过明度阶梯切换，指标识别色保持同一色相：
 * 睡眠 靛蓝紫 · 心率 珊瑚红 · HRV 翡翠绿 · 压力 琥珀橙 · 血氧 天蓝 · 体温 暖粉。
 * 状态色统一复用 {@link Ui} 的 SUCCESS / WARNING / DANGER / INFO。
 */
final class HealthTokens {
    static final int TONE_GOOD = 1, TONE_NEUTRAL = 0, TONE_WARN = -1, TONE_BAD = -2;

    private HealthTokens() {}

    static int sleep() { return Ui.DARK ? 0xff9a8cff : 0xff6c63d9; }
    static int sleepDeep() { return Ui.DARK ? 0xff7c6fff : 0xff4a3fd1; }
    static int sleepLight() { return Ui.DARK ? 0xff9a90ff : 0xff7568e8; }
    static int sleepRem() { return Ui.DARK ? 0xffb99eff : 0xff9c7bf2; }
    static int sleepAwake() { return Ui.WARNING; }

    static int heart() { return Ui.DARK ? 0xffff7b7b : 0xffe85d5d; }
    static int hrv() { return Ui.DARK ? 0xff3bd6a4 : 0xff15996c; }
    static int pressure() { return Ui.DARK ? 0xffffb454 : 0xffb56f12; }
    static int spo2() { return Ui.DARK ? 0xff5bb8ff : 0xff2e90e0; }
    static int temp() { return Ui.DARK ? 0xffe89bc2 : 0xffbd6698; }
    static int activity() { return Ui.DARK ? 0xff55c8c8 : 0xff2f9e9e; }

    /** 压力四档：青 → 蓝 → 橙 → 红。 */
    static int pressureRelaxed() { return Ui.DARK ? 0xff4ad4cc : 0xff12857e; }
    static int pressureNormal() { return Ui.DARK ? 0xff63a9ff : 0xff3f8ee8; }
    static int pressureHigh() { return pressure(); }
    static int pressureVeryHigh() { return Ui.DARK ? 0xffff7d7d : 0xffe55959; }

    static int pressureTierColor(double value) {
        if (value < 30) return pressureRelaxed();
        if (value < 55) return pressureNormal();
        if (value < 75) return pressureHigh();
        return pressureVeryHigh();
    }

    static int metricColor(String id) {
        switch (id == null ? "" : id) {
            case HealthMetrics.SLEEP: return sleep();
            case HealthMetrics.HEART_RATE: return heart();
            case HealthMetrics.HRV: return hrv();
            case HealthMetrics.PRESSURE: return pressure();
            case HealthMetrics.SPO2: return spo2();
            case HealthMetrics.TEMPERATURE: return temp();
            case HealthMetrics.STEPS:
            case HealthMetrics.DISTANCE:
            case HealthMetrics.CALORIES:
            case HealthMetrics.ACTIVITY_SCORE:
            case HealthMetrics.SPORT: return activity();
            case HealthMetrics.EMOTION: return Ui.PRIMARY;
            case HealthMetrics.CYCLE: return Ui.INFO;
            default: return Ui.PRIMARY;
        }
    }

    static int toneColor(int tone) {
        switch (tone) {
            case TONE_GOOD: return Ui.SUCCESS;
            case TONE_WARN: return Ui.WARNING;
            case TONE_BAD: return Ui.DANGER;
            case TONE_NEUTRAL: default: return Ui.TEXT2;
        }
    }

    static int tint(int color, float alpha) { return MonetPalette.alpha(color, alpha); }
}