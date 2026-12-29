package io.github.xleaptic;

/**
 * Immutable resolved tokens for one (style, mode, palette) combination. Pure Java: the same
 * instance drives Ui on device and the offline preview token dump in tools.
 */
final class AppTheme {
    static final String APPLE = "apple", MIUIX = "miuix";
    static final String MODE_SYSTEM = "system", MODE_LIGHT = "light", MODE_DARK = "dark";
    static final String PALETTE_MONET = "monet";
    static final int DEFAULT_SEED = 0xffe8730c;
    /** Preset seeds: {id, 中文名, hex}. Monet itself resolves a runtime seed. */
    static final String[][] PRESETS = {
            {"orange", "落日橙", "#E8730C"},
            {"blue", "晴空蓝", "#2F6BDE"},
            {"purple", "暮光紫", "#7A52D9"},
            {"pink", "樱花粉", "#D6507E"},
            {"teal", "薄荷青", "#1E8C82"},
            {"gold", "琥珀金", "#B8860B"},
            {"red", "朱砂红", "#C8412F"},
            {"indigo", "靛蓝", "#4457C9"},
    };

    final String style, mode, paletteId, paletteLabel;
    final boolean dark, apple, miuix;
    final int seed;

    // surfaces & text
    final int bg, card, card2, text, text2, text3, line, ripple;
    // accent roles
    final int primary, onPrimary, primaryContainer, onPrimaryContainer, onPrimaryContainer2, soft;
    // semantic
    final int danger, warning, success, info;
    // charts
    final int chartHeart, chartHrv, chartSpo2, chartTemp, chartPressure;
    final int sleepDeep, sleepLight, sleepRem, sleepAwake;
    final int ringSteps, ringDistance, ringCalories;
    // shape tokens (dp)
    final int cardRadiusDp, rowRadiusDp, buttonRadiusDp;

    private AppTheme(String style, String mode, String paletteId, String paletteLabel, boolean dark, int seed) {
        this.style = style;
        this.mode = mode;
        this.paletteId = paletteId;
        this.paletteLabel = paletteLabel;
        this.dark = dark;
        this.apple = APPLE.equals(style);
        this.miuix = !apple;
        this.seed = seed;

        int p = seed;
        primary = MonetPalette.tone(p, dark ? 80 : 42, 1.0);
        onPrimary = dark ? MonetPalette.tone(p, 20, 1.0) : MonetPalette.tone(p, 100, 0.4);
        primaryContainer = MonetPalette.tone(p, dark ? 30 : 90, 1.0);
        onPrimaryContainer = dark ? MonetPalette.tone(p, 92, 0.9) : MonetPalette.tone(p, 12, 1.0);
        onPrimaryContainer2 = dark ? MonetPalette.tone(p, 76, 0.9) : MonetPalette.tone(p, 32, 1.0);

        if (apple) {
            bg = dark ? 0xff000000 : MonetPalette.tone(p, 95.5, 0.05);
            card = dark ? MonetPalette.tone(p, 11, 0.05) : 0xffffffff;
            card2 = dark ? MonetPalette.tone(p, 18, 0.05) : MonetPalette.tone(p, 92.5, 0.05);
        } else {
            bg = dark ? 0xff000000 : 0xfff7f7f7;
            card = dark ? 0xff1c1c1e : 0xffffffff;
            card2 = dark ? 0xff2c2c2e : 0xfff0f0f2;
        }
        text = dark ? MonetPalette.tone(p, 94, 0.05) : MonetPalette.tone(p, 11, 0.08);
        text2 = dark ? MonetPalette.tone(p, 68, 0.06) : MonetPalette.tone(p, 43, 0.08);
        text3 = dark ? MonetPalette.tone(p, 50, 0.05) : MonetPalette.tone(p, 55, 0.06);
        line = dark ? MonetPalette.tone(p, 24, 0.05) : MonetPalette.tone(p, 88, 0.06);
        ripple = dark ? 0x33ffffff : 0x1f000000;
        soft = MonetPalette.blend(primary, card, dark ? 0.20 : 0.12);

        success = MonetPalette.tone(0xff2e9e5b, dark ? 78 : 36, 1.0);
        warning = MonetPalette.tone(0xffc98a12, dark ? 82 : 40, 1.0);
        danger = MonetPalette.tone(0xffd5352b, dark ? 78 : 42, 1.0);
        info = MonetPalette.tone(0xff2f6bde, dark ? 80 : 42, 1.0);

        chartHeart = danger;
        chartHrv = MonetPalette.tone(0xffc8412f, dark ? 78 : 44, 1.0);
        chartSpo2 = info;
        chartTemp = MonetPalette.tone(0xff1e8c82, dark ? 80 : 40, 1.0);
        chartPressure = MonetPalette.tone(0xff1e8c82, dark ? 78 : 42, 1.0);

        sleepDeep = MonetPalette.tone(0xff5b4fd6, dark ? 76 : 46, 1.0);
        sleepLight = MonetPalette.tone(p, dark ? 62 : 70, 0.9);
        sleepRem = MonetPalette.tone(0xff1e9bb5, dark ? 78 : 46, 1.0);
        sleepAwake = warning;

        ringSteps = info;
        ringDistance = success;
        ringCalories = MonetPalette.tone(0xfff26b21, dark ? 80 : 52, 1.0);

        cardRadiusDp = apple ? 22 : 26;
        rowRadiusDp = apple ? 14 : 16;
        buttonRadiusDp = 26;
    }

    static boolean resolveDark(String mode, boolean systemDark) {
        if (MODE_DARK.equals(mode)) return true;
        if (MODE_LIGHT.equals(mode)) return false;
        return systemDark;
    }

    static String paletteLabel(String paletteId, String monetLabel) {
        if (PALETTE_MONET.equals(paletteId) || paletteId == null || paletteId.isEmpty())
            return monetLabel == null ? "Monet 壁纸取色" : monetLabel;
        for (String[] preset : PRESETS) if (preset[0].equals(paletteId)) return preset[1];
        return "Monet 壁纸取色";
    }

    static int presetSeed(String paletteId) {
        for (String[] preset : PRESETS) if (preset[0].equals(paletteId)) return MonetPalette.parse(preset[2]);
        return 0;
    }

    /** Resolves the full token set. For Monet, {@code seed} is the runtime seed colour. */
    static AppTheme resolve(String style, String mode, String paletteId, boolean systemDark, int seed, String monetLabel) {
        String s = APPLE.equals(style) ? APPLE : MIUIX;
        String m = MODE_DARK.equals(mode) || MODE_LIGHT.equals(mode) ? mode : MODE_SYSTEM;
        String palette = paletteId == null || paletteId.isEmpty() ? PALETTE_MONET : paletteId;
        int usedSeed;
        String label;
        if (PALETTE_MONET.equals(palette)) {
            usedSeed = seed == 0 ? DEFAULT_SEED : seed;
            label = paletteLabel(palette, monetLabel);
        } else {
            int preset = presetSeed(palette);
            if (preset == 0) {
                palette = PALETTE_MONET;
                usedSeed = seed == 0 ? DEFAULT_SEED : seed;
                label = paletteLabel(palette, monetLabel);
            } else {
                usedSeed = preset;
                label = paletteLabel(palette, monetLabel);
            }
        }
        return new AppTheme(s, m, palette, label, resolveDark(m, systemDark), usedSeed);
    }

    /** Identity of a resolved theme; MainActivity compares it in onResume to recreate on change. */
    String key() {
        return style + "|" + mode + "|" + paletteId + "|" + (dark ? "d" : "l") + "|" + Integer.toHexString(seed);
    }

    /**
     * Minimum WCAG contrast among the pairs that carry text: body text on background/card,
     * secondary text on card, and primary button text on primary. Must stay above 4.5.
     */
    double minTextContrast() {
        return Math.min(
                Math.min(MonetPalette.contrast(text, bg), MonetPalette.contrast(text, card)),
                Math.min(MonetPalette.contrast(text2, card), MonetPalette.contrast(onPrimary, primary)));
    }
}