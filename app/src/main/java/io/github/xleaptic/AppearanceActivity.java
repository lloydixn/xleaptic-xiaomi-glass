package io.github.xleaptic;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 我的 · 外观: UI style (Miuix / Apple), light-dark mode (follow system / light / dark) and
 * palette (Monet wallpaper colours or 8 preset seeds). Any change persists and recreates the
 * Activity immediately; MainActivity picks the change up in onResume via {@link ThemeEngine#ensure}.
 */
public final class AppearanceActivity extends Activity {
    private static final int REQ_GLASS = 7401;

    private void pickGlassImage() {
        android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        startActivityForResult(intent, REQ_GLASS);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_GLASS || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (!GlassBackground.importImage(this, data.getData())) {
            android.widget.Toast.makeText(this, "无法读取这张图片", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        recreate();
    }

    private Ui ui;
    private LinearLayout content;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ThemeEngine.apply(this);
        ui = new Ui(this);
        AppTheme theme = ThemeEngine.current(this);

        LinearLayout root = ui.col();
        root.setBackgroundColor(Ui.BG);
        android.graphics.drawable.Drawable glass = GlassBackground.drawable(this);
        if (glass != null) root.setBackground(glass);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        LinearLayout top = ui.row();
        ui.pad(top, 12, 10);
        TextView back = ui.text("‹ 我的", 15, Ui.PRIMARY, true);
        ui.pad(back, 8, 8);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView title = ui.text("外观", 18, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        ui.flex(top, title);
        TextView spacer = ui.text("‹ 我的", 15, Ui.PRIMARY, true);
        spacer.setAlpha(0f);
        ui.pad(spacer, 8, 8);
        top.addView(spacer);
        root.addView(top);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = ui.col();
        ui.pad(content, 16, 6);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        build(theme);
    }

    @Override protected void onResume() {
        super.onResume();
        ThemeEngine.ensure(this);
    }

    private void build(AppTheme theme) {
        // ---- live preview card ----
        // 用 AppTheme.resolve 按当前风格/深浅/seed 解析真实 token 绘制预览，不硬编码白底。
        AppTheme previewTheme = AppTheme.resolve(theme.style, theme.mode, theme.paletteId, theme.dark,
                theme.seed, theme.paletteLabel);
        LinearLayout preview = ui.col();
        preview.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 22 : 26));
        ui.pad(preview, 16, 14);
        LinearLayout swatches = ui.row();
        int[] colors = {previewTheme.bg, previewTheme.card, previewTheme.primary, previewTheme.primaryContainer,
                previewTheme.soft, previewTheme.text};
        for (int i = 0; i < colors.length; i++) {
            View dot = new View(this);
            GradientDrawable oval = new GradientDrawable();
            oval.setShape(GradientDrawable.OVAL);
            oval.setColor(colors[i]);
            oval.setStroke(Math.max(1, ui.dp(1)), Ui.LINE);
            dot.setBackground(oval);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(34), ui.dp(34));
            lp.rightMargin = ui.dp(8);
            swatches.addView(dot, lp);
        }
        preview.addView(swatches);
        ui.gap(preview, 10);
        preview.addView(stylePreview(previewTheme));
        ui.gap(preview, 10);
        String styleName = previewTheme.apple ? "Apple 风格" : "Miuix 风格";
        String modeName = AppTheme.MODE_SYSTEM.equals(previewTheme.mode) ? "跟随系统（当前" + (previewTheme.dark ? "深色" : "浅色") + "）"
                : previewTheme.dark ? "深色" : "浅色";
        preview.addView(ui.text(styleName + " · " + modeName, 16, Ui.TEXT, true));
        ui.gap(preview, 3);
        preview.addView(ui.text("取色：" + previewTheme.paletteLabel + " · 种子 " + MonetPalette.hex(previewTheme.seed).toUpperCase(), 12, Ui.TEXT2, false));
        if (AppTheme.PALETTE_MONET.equals(previewTheme.paletteId)) {
            preview.addView(ui.text("来源：" + ThemeEngine.monetSourceLabel(this), 11, Ui.TEXT3, false));
        }
        content.addView(preview);
        ui.gap(content, 18);

        // ---- UI scheme ----
        content.addView(ui.text("UI 方案", 15, Ui.TEXT2, true));
        ui.gap(content, 8);
        content.addView(schemeCard(UiScheme.MAIN, "当前主界面", "现有健康首页，默认方案"));
        ui.gap(content, 8);
        content.addView(schemeCard(UiScheme.A, "A 今日状态", "先给结论和状态分，再看夜间体征与参考区间"));
        ui.gap(content, 8);
        content.addView(schemeCard(UiScheme.C, "C 摘要卡片", "大标题、状态卡、两列指标卡片和亮点趋势"));
        ui.gap(content, 18);

        if (FeatureFlags.GLASS) {
            content.addView(ui.text("自定义背景", 15, Ui.TEXT2, true));
            ui.gap(content, 8);
            content.addView(ui.text(GlassBackground.enabled(this)
                    ? "已设置背景图。卡片使用半透明，背景可模糊后从卡片后透出。"
                    : "选择一张图片作为应用背景。未选择时保持当前界面。", 13, Ui.TEXT2, false));
            ui.gap(content, 8);
            content.addView(ui.button("选择背景图片", true, this::pickGlassImage));
            ui.gap(content, 8);
            LinearLayout blurCard = ui.col();
            blurCard.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 18 : 22));
            ui.pad(blurCard, 14, 12);
            LinearLayout blurHead = ui.row();
            ui.flex(blurHead, ui.text("卡片模糊度", 15, Ui.TEXT, true));
            final TextView blurLabel = ui.text(GlassBackground.blurStrength(this) + "", 15, Ui.PRIMARY, true);
            blurHead.addView(blurLabel);
            blurCard.addView(blurHead);
            ui.gap(blurCard, 4);
            blurCard.addView(ui.text("向右增强背景模糊，卡片会更透。松手后生效。", 12, Ui.TEXT2, false));
            ui.gap(blurCard, 8);
            BlurStrengthBar blurBar = new BlurStrengthBar(this, GlassBackground.blurStrength(this));
            blurBar.setListener((progress, finished) -> {
                blurLabel.setText(String.valueOf(progress));
                if (finished) {
                    GlassBackground.setBlurStrength(AppearanceActivity.this, progress);
                    recreate();
                }
            });
            blurCard.addView(blurBar, new LinearLayout.LayoutParams(-1, -2));
            content.addView(blurCard);
            ui.gap(content, 8);
            content.addView(ui.button("清除背景图片", false, () -> {
                GlassBackground.clear(this);
                recreate();
            }));
            ui.gap(content, 18);
        }

        // ---- style ----
        content.addView(ui.text("界面风格", 15, Ui.TEXT2, true));
        ui.gap(content, 8);
        content.addView(choiceCard("miuix", "Miuix 风格", "HyperOS 气质：通栏底栏、大圆角卡片、胶囊主按钮"));
        ui.gap(content, 8);
        content.addView(choiceCard("apple", "Apple 风格", "iOS 气质：悬浮玻璃胶囊底栏、inset 卡片、苹果开关"));
        ui.gap(content, 18);

        // ---- mode ----
        content.addView(ui.text("深浅模式", 15, Ui.TEXT2, true));
        ui.gap(content, 8);
        String[] modes = {"system", "light", "dark"};
        String[] labels = {"跟随系统", "浅色", "深色"};
        int currentMode = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i].equals(theme.mode)) currentMode = i;
        content.addView(new SegmentedControl(this, ui, labels, currentMode, index -> {
            ThemeEngine.setMode(this, modes[index]);
            recreate();
        }));
        ui.gap(content, 18);

        // ---- palette ----
        content.addView(ui.text("取色方案", 15, Ui.TEXT2, true));
        ui.gap(content, 8);
        content.addView(monetCard(theme));
        ui.gap(content, 10);
        LinearLayout presetsWrap = ui.col();
        presetsWrap.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(presetsWrap, 10, 12);
        for (int row = 0; row < 2; row++) {
            LinearLayout line = ui.row();
            line.setGravity(Gravity.TOP);
            for (int col = 0; col < 4; col++) {
                String[] preset = AppTheme.PRESETS[row * 4 + col];
                line.addView(presetCell(preset, preset[0].equals(theme.paletteId)), new LinearLayout.LayoutParams(0, -2, 1));
            }
            presetsWrap.addView(line);
            if (row == 0) ui.gap(presetsWrap, 10);
        }
        content.addView(presetsWrap);
        ui.gap(content, 14);

        content.addView(ui.text("Monet 取色：Android 12+ 读取系统壁纸调色板（system_accent1）；较低版本回退壁纸主色；均不可用时使用默认暖橙。预设为种子色，深浅模式下自动生成协调的背景/卡片/文字/主色角色并校验对比度。切换后立即生效。", 11, Ui.TEXT3, false));
        ui.gap(content, 18);
    }

    /** 按解析出的真实 token 绘制风格小样：Apple 悬浮胶囊底栏 + 22dp 卡；Miuix 通栏底栏 + 26dp 卡。 */
    private View stylePreview(AppTheme t) {
        LinearLayout screen = ui.col();
        screen.setBackgroundColor(t.bg);
        ui.pad(screen, 12, 12);

        // 小样卡片：圆角取该风格 cardRadiusDp（Apple 22 / Miuix 26）。
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(t.card, t.cardRadiusDp));
        ui.pad(card, 12, 10);
        LinearLayout title = ui.row();
        View dot = new View(this);
        GradientDrawable od = new GradientDrawable();
        od.setShape(GradientDrawable.OVAL);
        od.setColor(t.primary);
        dot.setBackground(od);
        title.addView(dot, ui.dp(10), ui.dp(10));
        ui.gap(title, 8);
        title.addView(mockBar(t.text3), new LinearLayout.LayoutParams(0, ui.dp(8), 1f));
        card.addView(title);
        ui.gap(card, 10);
        card.addView(mockBar(t.line), new LinearLayout.LayoutParams(-1, ui.dp(8)));
        ui.gap(card, 6);
        LinearLayout second = ui.row();
        second.addView(mockBar(t.line), new LinearLayout.LayoutParams(0, ui.dp(8), 0.64f));
        second.addView(new View(this), new LinearLayout.LayoutParams(0, ui.dp(8), 0.36f));
        card.addView(second);
        screen.addView(card);
        ui.gap(screen, 12);

        // 底栏：Apple = 悬浮胶囊（圆角 31dp、描边）；Miuix = 贴底通栏。
        LinearLayout bar = ui.row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        if (t.apple) {
            GradientDrawable bg = ui.shape(t.card2, 31);
            bg.setStroke(Math.max(1, ui.dp(1)), t.line);
            bar.setBackground(bg);
            ui.pad(bar, 12, 7);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.leftMargin = ui.dp(6);
            bp.rightMargin = ui.dp(6);
            screen.addView(bar, bp);
        } else {
            bar.setBackgroundColor(t.card2);
            ui.pad(bar, 12, 8);
            screen.addView(bar);
        }
        for (int i = 0; i < 3; i++) {
            View tab = new View(this);
            GradientDrawable td = new GradientDrawable();
            td.setShape(GradientDrawable.OVAL);
            td.setColor(t.text3);
            tab.setBackground(td);
            bar.addView(tab, ui.dp(7), ui.dp(7));
            if (i < 2) ui.gap(bar, 10);
        }
        ui.flex(bar, new View(this));
        bar.addView(mockSwitch(t));
        return screen;
    }

    private View mockBar(int color) {
        View v = new View(this);
        v.setBackgroundColor(color);
        v.setAlpha(0.6f);
        return v;
    }

    /** 开关小样：主色轨道 + 白球 knob（iOS / HyperOS 通用比例）。 */
    private View mockSwitch(AppTheme t) {
        LinearLayout track = new LinearLayout(this);
        GradientDrawable td = new GradientDrawable();
        td.setShape(GradientDrawable.RECTANGLE);
        td.setColor(t.primary);
        td.setCornerRadius(ui.dp(10));
        track.setBackground(td);
        track.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        ui.pad(track, 2, 2);
        View knob = new View(this);
        GradientDrawable kd = new GradientDrawable();
        kd.setShape(GradientDrawable.OVAL);
        kd.setColor(0xffffffff);
        knob.setBackground(kd);
        track.addView(knob, ui.dp(16), ui.dp(16));
        track.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(34), ui.dp(20)));
        return track;
    }

    private View choiceCard(String style, String title, String desc) {
        boolean selected = style.equals(ThemeEngine.style(this));
        LinearLayout card = ui.row();
        card.setBackground(selected ? ui.outline(Ui.SOFT, Ui.PRIMARY, 1.5f, ui.APPLE ? 18 : 22) : ui.shape(Ui.CARD, ui.APPLE ? 18 : 22));
        ui.pad(card, 14, 12);
        ui.click(card, () -> {
            ThemeEngine.setStyle(this, style);
            recreate();
        }, selected ? Ui.SOFT : Ui.CARD, ui.APPLE ? 18 : 22);
        LinearLayout texts = ui.col();
        texts.addView(ui.text(title, 16, Ui.TEXT, true));
        ui.gap(texts, 2);
        texts.addView(ui.text(desc, 12, Ui.TEXT2, false));
        ui.flex(card, texts);
        if (selected) card.addView(new GlyphView(this, "check", Ui.PRIMARY, 20),
                new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        else card.addView(new View(this), new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        return card;
    }

    private View monetCard(AppTheme theme) {
        boolean selected = AppTheme.PALETTE_MONET.equals(theme.paletteId);
        LinearLayout card = ui.row();
        card.setBackground(selected ? ui.outline(Ui.SOFT, Ui.PRIMARY, 1.5f, ui.APPLE ? 18 : 22) : ui.shape(Ui.CARD, ui.APPLE ? 18 : 22));
        ui.pad(card, 14, 12);
        ui.click(card, () -> {
            ThemeEngine.setPalette(this, AppTheme.PALETTE_MONET);
            recreate();
        }, selected ? Ui.SOFT : Ui.CARD, ui.APPLE ? 18 : 22);
        card.addView(swatchCircle(theme.seed, 30, selected));
        ui.gap(card, 12);
        LinearLayout texts = ui.col();
        texts.addView(ui.text("Monet 壁纸取色", 16, Ui.TEXT, true));
        ui.gap(texts, 2);
        texts.addView(ui.text("从壁纸/系统调色板提取种子，自动生成整套角色色", 12, Ui.TEXT2, false));
        ui.flex(card, texts);
        if (selected) card.addView(new GlyphView(this, "check", Ui.PRIMARY, 20));
        return card;
    }

    private View presetCell(String[] preset, boolean selected) {
        LinearLayout cell = ui.col();
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.pad(cell, 2, 6);
        int seed = MonetPalette.parse(preset[2]);
        cell.addView(swatchCircle(seed, 34, selected));
        ui.gap(cell, 5);
        TextView name = ui.text(preset[1], 11, selected ? Ui.PRIMARY : Ui.TEXT2, selected);
        cell.addView(name);
        ui.click(cell, () -> {
            ThemeEngine.setPalette(this, preset[0]);
            recreate();
        }, Ui.CARD, 14);
        cell.setContentDescription(preset[1] + (selected ? "，已选中" : ""));
        return cell;
    }

    private View swatchCircle(int color, int sizeDp, boolean selected) {
        View dot = new View(this);
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(color);
        if (selected) {
            oval.setStroke(ui.dp(2), Ui.PRIMARY);
        } else {
            oval.setStroke(Math.max(1, ui.dp(1)), MonetPalette.alpha(Ui.TEXT3, 0.4f));
        }
        dot.setBackground(oval);
        dot.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(sizeDp), ui.dp(sizeDp)));
        return dot;
    }

    private View schemeCard(String scheme, String title, String desc) {
        boolean selected = scheme.equals(UiScheme.get(this));
        LinearLayout card = ui.row();
        card.setBackground(selected ? ui.outline(Ui.SOFT, Ui.PRIMARY, 1.5f, ui.APPLE ? 18 : 22) : ui.shape(Ui.CARD, ui.APPLE ? 18 : 22));
        ui.pad(card, 14, 12);
        ui.click(card, () -> {
            UiScheme.set(this, scheme);
            recreate();
        }, selected ? Ui.SOFT : Ui.CARD, ui.APPLE ? 18 : 22);
        LinearLayout texts = ui.col();
        texts.addView(ui.text(title, 16, Ui.TEXT, true));
        ui.gap(texts, 2);
        texts.addView(ui.text(desc, 12, Ui.TEXT2, false));
        ui.flex(card, texts);
        if (selected) card.addView(new GlyphView(this, "check", Ui.PRIMARY, 20),
                new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        else card.addView(new View(this), new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        return card;
    }
}
