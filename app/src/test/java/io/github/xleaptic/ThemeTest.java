package io.github.xleaptic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** v0.5 theme engine: style / mode / palette resolution and WCAG contrast guarantees. */
public class ThemeTest {

    private static int alpha(int color) { return (color >>> 24) & 0xff; }

    @Test public void defaultsAreMiuixSystemMonetWithWarmOrangeSeed() {
        AppTheme t = AppTheme.resolve(null, null, null, false, 0, null);
        assertEquals(AppTheme.MIUIX, t.style);
        assertEquals(AppTheme.MODE_SYSTEM, t.mode);
        assertEquals(AppTheme.PALETTE_MONET, t.paletteId);
        assertEquals(AppTheme.DEFAULT_SEED, t.seed);
        assertFalse(t.dark);
        assertTrue(t.miuix);
        assertEquals(AppTheme.MIUIX, AppTheme.resolve("bogus", "bogus", "bogus", false, 0, null).style);
        assertEquals(AppTheme.PALETTE_MONET, AppTheme.resolve("apple", "light", "nope", false, 0, null).paletteId);
    }

    @Test public void modeResolvesAgainstSystemDark() {
        assertFalse(AppTheme.resolveDark(AppTheme.MODE_SYSTEM, false));
        assertTrue(AppTheme.resolveDark(AppTheme.MODE_SYSTEM, true));
        assertFalse(AppTheme.resolveDark(AppTheme.MODE_LIGHT, true));
        assertTrue(AppTheme.resolveDark(AppTheme.MODE_DARK, false));
        assertTrue(AppTheme.resolve(null, AppTheme.MODE_SYSTEM, null, true, 0, null).dark);
        assertFalse(AppTheme.resolve(null, AppTheme.MODE_LIGHT, null, true, 0, null).dark);
        assertTrue(AppTheme.resolve(null, AppTheme.MODE_DARK, null, false, 0, null).dark);
    }

    @Test public void eightPresetSeedsAreAllShipped() {
        // v0.6：8 个 seed 全做，id / 中文名 / hex 与 MonetPalette 预设一一对应
        String[][] expected = {
                {"orange", "落日橙", "#E8730C"},
                {"blue", "晴空蓝", "#2F6BDE"},
                {"purple", "暮光紫", "#7A52D9"},
                {"pink", "樱花粉", "#D6507E"},
                {"teal", "薄荷青", "#1E8C82"},
                {"gold", "琥珀金", "#B8860B"},
                {"red", "朱砂红", "#C8412F"},
                {"indigo", "靛蓝", "#4457C9"},
        };
        assertEquals(8, AppTheme.PRESETS.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i][0], AppTheme.PRESETS[i][0]);
            assertEquals(expected[i][1], AppTheme.PRESETS[i][1]);
            assertEquals(expected[i][2], AppTheme.PRESETS[i][2]);
            int seed = MonetPalette.parse(expected[i][2]);
            assertEquals(seed, AppTheme.presetSeed(expected[i][0]));
            // 每个预设 × 2 风格 × 2 模式 都能解析且主色不透明
            for (String style : new String[]{AppTheme.APPLE, AppTheme.MIUIX}) {
                for (String mode : new String[]{AppTheme.MODE_LIGHT, AppTheme.MODE_DARK}) {
                    AppTheme t = AppTheme.resolve(style, mode, expected[i][0], false, 0, null);
                    assertEquals(seed, t.seed);
                    assertEquals(expected[i][1], t.paletteLabel);
                    assertEquals(0xff, alpha(t.primary));
                }
            }
        }
    }

    @Test public void allPresetsAreDistinctAndNotTheOldGreen() {
        int oldGreen = 0xff1b694e, oldForest = 0xff173f33;
        assertTrue(AppTheme.PRESETS.length >= 6);
        for (int i = 0; i < AppTheme.PRESETS.length; i++) {
            int seed = MonetPalette.parse(AppTheme.PRESETS[i][2]);
            assertNotEquals(oldGreen, seed);
            assertNotEquals(oldForest, seed);
            assertEquals(0xff, alpha(seed));
            AppTheme light = AppTheme.resolve("miuix", "light", AppTheme.PRESETS[i][0], false, 0, null);
            assertEquals(seed, light.seed);
            assertEquals(AppTheme.PRESETS[i][1], light.paletteLabel);
            for (int j = i + 1; j < AppTheme.PRESETS.length; j++) {
                int other = MonetPalette.parse(AppTheme.PRESETS[j][2]);
                assertNotEquals("duplicate preset seed " + AppTheme.PRESETS[i][0], seed, other);
            }
        }
        assertEquals(0, AppTheme.presetSeed("monet"));
        assertEquals(0, AppTheme.presetSeed("not-a-preset"));
    }

    @Test public void everyPresetStyleAndModeMeetsWcagTextContrast() {
        for (String[] preset : AppTheme.PRESETS) {
            for (String style : new String[]{AppTheme.APPLE, AppTheme.MIUIX}) {
                for (String mode : new String[]{AppTheme.MODE_LIGHT, AppTheme.MODE_DARK}) {
                    AppTheme t = AppTheme.resolve(style, mode, preset[0], false, 0, null);
                    String id = preset[0] + "/" + style + "/" + mode;
                    assertTrue(id + " text/bg " + MonetPalette.contrast(t.text, t.bg), MonetPalette.contrast(t.text, t.bg) >= 4.5);
                    assertTrue(id + " text/card " + MonetPalette.contrast(t.text, t.card), MonetPalette.contrast(t.text, t.card) >= 4.5);
                    assertTrue(id + " text2/card " + MonetPalette.contrast(t.text2, t.card), MonetPalette.contrast(t.text2, t.card) >= 4.5);
                    assertTrue(id + " text2/bg " + MonetPalette.contrast(t.text2, t.bg), MonetPalette.contrast(t.text2, t.bg) >= 4.5);
                    assertTrue(id + " text/bg2 " + MonetPalette.contrast(t.text, t.card2), MonetPalette.contrast(t.text, t.card2) >= 4.5);
                    assertTrue(id + " onPrimary/primary " + MonetPalette.contrast(t.onPrimary, t.primary),
                            MonetPalette.contrast(t.onPrimary, t.primary) >= 4.5);
                    assertTrue(id + " minTextContrast " + t.minTextContrast(), t.minTextContrast() >= 4.5);
                    assertTrue(id + " onPrimaryContainer/container",
                            MonetPalette.contrast(t.onPrimaryContainer, t.primaryContainer) >= 4.5);
                    assertEquals(0xff, alpha(t.bg));
                    assertEquals(0xff, alpha(t.card));
                    assertEquals(0xff, alpha(t.primary));
                }
            }
        }
    }

    @Test public void monetSeedDrivesAccentPerTheme() {
        int orange = MonetPalette.parse("#E8730C"), blue = MonetPalette.parse("#2F6BDE");
        AppTheme o = AppTheme.resolve("miuix", "light", "monet", false, orange, "Monet 壁纸取色");
        AppTheme b = AppTheme.resolve("miuix", "light", "monet", false, blue, "Monet 壁纸取色");
        assertNotEquals(o.primary, b.primary);
        assertEquals(orange, o.seed);
        assertEquals("Monet 壁纸取色", o.paletteLabel);
        AppTheme oDark = AppTheme.resolve("miuix", "dark", "monet", false, orange, null);
        assertTrue("dark primary should be lighter than light primary",
                MonetPalette.lightness(oDark.primary) > MonetPalette.lightness(o.primary));
        // preset ignores the runtime seed
        AppTheme preset = AppTheme.resolve("miuix", "light", "blue", false, orange, null);
        assertEquals(blue, preset.seed);
    }

    @Test public void twoStylesShareRolesButDifferInSurfaceAndRadiusTokens() {
        AppTheme apple = AppTheme.resolve("apple", "light", "orange", false, 0, null);
        AppTheme miuix = AppTheme.resolve("miuix", "light", "orange", false, 0, null);
        assertTrue(apple.apple);
        assertFalse(apple.miuix);
        assertTrue(miuix.miuix);
        assertEquals(miuix.primary, apple.primary);
        assertEquals(miuix.text, apple.text);
        assertNotEquals("Apple bg is tinted; Miuix light bg is #F7F7F7", apple.bg, miuix.bg);
        assertEquals(0xfff7f7f7, miuix.bg);
        assertEquals(0xffffffff, miuix.card);
        assertEquals(0xffffffff, apple.card);
        assertTrue(apple.cardRadiusDp < miuix.cardRadiusDp);
        // dark: Miuix bg is pure black, card #1C1C1E
        AppTheme miuixDark = AppTheme.resolve("miuix", "dark", "orange", false, 0, null);
        assertEquals(0xff000000, miuixDark.bg);
        assertEquals(0xff1c1c1e, miuixDark.card);
        AppTheme appleDark = AppTheme.resolve("apple", "dark", "orange", false, 0, null);
        assertEquals(0xff000000, appleDark.bg);
        assertNotEquals(miuixDark.card, appleDark.card);
    }

    @Test public void themeKeyChangesWithEveryAxis() {
        AppTheme base = AppTheme.resolve("miuix", "system", "monet", false, 0xffe8730c, null);
        assertNotEquals(base.key(), AppTheme.resolve("apple", "system", "monet", false, 0xffe8730c, null).key());
        assertNotEquals(base.key(), AppTheme.resolve("miuix", "dark", "monet", false, 0xffe8730c, null).key());
        assertNotEquals(base.key(), AppTheme.resolve("miuix", "system", "monet", true, 0xffe8730c, null).key());
        assertNotEquals(base.key(), AppTheme.resolve("miuix", "system", "monet", false, 0xff2f6bde, null).key());
        assertNotEquals(base.key(), AppTheme.resolve("miuix", "system", "blue", false, 0xffe8730c, null).key());
        assertEquals(base.key(), AppTheme.resolve("miuix", "system", "monet", false, 0xffe8730c, null).key());
    }

    @Test public void semanticColoursDifferAndStayOpaque() {
        for (String mode : new String[]{AppTheme.MODE_LIGHT, AppTheme.MODE_DARK}) {
            AppTheme t = AppTheme.resolve("miuix", mode, "teal", false, 0, null);
            assertNotEquals(t.danger, t.success);
            assertNotEquals(t.danger, t.warning);
            assertNotEquals(t.success, t.info);
            assertNotEquals(t.primary, t.text2);
            assertNotEquals(t.sleepDeep, t.sleepLight);
            for (int c : new int[]{t.danger, t.warning, t.success, t.info, t.chartHeart, t.chartHrv, t.chartSpo2,
                    t.chartTemp, t.chartPressure, t.sleepDeep, t.sleepLight, t.sleepRem, t.sleepAwake,
                    t.ringSteps, t.ringDistance, t.ringCalories}) {
                assertEquals(0xff, alpha(c));
            }
        }
    }

    @Test public void fourStyleModeCombosMeetIconAndTertiaryTextContrast() {
        // T12：四组合（Apple/Miuix × 浅/深）字阶不变，三级文字与指标识别色对卡片/背景对比 ≥ 3:1。
        AppTheme before = Ui.theme();
        try {
            for (String style : new String[]{AppTheme.APPLE, AppTheme.MIUIX}) {
                for (String mode : new String[]{AppTheme.MODE_LIGHT, AppTheme.MODE_DARK}) {
                    for (String[] preset : AppTheme.PRESETS) {
                        AppTheme t = AppTheme.resolve(style, mode, preset[0], false, 0, null);
                        String id = preset[0] + "/" + style + "/" + mode;
                        assertTrue(id + " text3/card " + MonetPalette.contrast(t.text3, t.card),
                                MonetPalette.contrast(t.text3, t.card) >= 3.0);
                        assertTrue(id + " text3/bg " + MonetPalette.contrast(t.text3, t.bg),
                                MonetPalette.contrast(t.text3, t.bg) >= 3.0);
                    }
                    AppTheme t = AppTheme.resolve(style, mode, "orange", false, 0, null);
                    String id = style + "/" + mode;
                    Ui.setTheme(t);
                    int[] icons = {HealthTokens.sleep(), HealthTokens.heart(), HealthTokens.hrv(),
                            HealthTokens.pressure(), HealthTokens.spo2(), HealthTokens.temp(),
                            HealthTokens.activity(), HealthTokens.pressureRelaxed(),
                            HealthTokens.pressureNormal(), HealthTokens.pressureVeryHigh()};
                    for (int c : icons) {
                        assertTrue(id + " icon/card " + MonetPalette.hex(c) + " "
                                        + MonetPalette.contrast(c, t.card),
                                MonetPalette.contrast(c, t.card) >= 3.0);
                    }
                }
            }
        } finally {
            Ui.setTheme(before);
        }
    }

    @Test public void monetPaletteBasics() {
        assertEquals(0xffe8730c, MonetPalette.parse("#E8730C"));
        assertEquals("#E8730C", MonetPalette.hex(0xffe8730c));
        assertEquals(0xff000000, MonetPalette.parse("bogus"));
        assertTrue(MonetPalette.contrast(0xffffffff, 0xff000000) > 20.9);
        assertTrue(MonetPalette.contrast(0xff000000, 0xff000000) < 1.01);
        // tone() always returns an opaque in-gamut colour and respects light/dark ordering
        int light = MonetPalette.tone(0xff2f6bde, 40, 1.0);
        int dark = MonetPalette.tone(0xff2f6bde, 80, 1.0);
        assertEquals(0xff, alpha(light));
        assertEquals(0xff, alpha(dark));
        assertTrue(MonetPalette.lightness(dark) > MonetPalette.lightness(light));
        assertTrue(MonetPalette.lightness(MonetPalette.tone(0xff123456, 100, 0.5)) > 99.0);
        assertTrue(MonetPalette.lightness(MonetPalette.tone(0xff123456, 0, 0.5)) < 1.0);
    }
}