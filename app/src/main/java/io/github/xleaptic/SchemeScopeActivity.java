package io.github.xleaptic;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 戒指设置 → 方案作用域：管理音乐 / 视频 / 桌面三个日常方案适用的 App 名单。 */
public final class SchemeScopeActivity extends Activity {
    private Ui ui;
    private LinearLayout cards;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui = new Ui(this);
        LinearLayout root = ui.col();
        root.setBackgroundColor(Ui.PAPER);
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        LinearLayout heading = ui.row();
        ui.pad(heading, 20, 12);
        TextView back = ui.text("‹  我的戒指", 14, Ui.GREEN, true);
        ui.pad(back, 0, 8);
        back.setOnClickListener(v -> finish());
        heading.addView(back);
        ui.gap(heading, 10);
        TextView title = ui.text("戒指设置", 25, Ui.INK, true);
        ui.flex(heading, title);
        TextView brand = ui.text(getString(R.string.app_name), 16, Ui.GREEN, true);
        brand.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD_ITALIC));
        heading.addView(brand);
        root.addView(heading);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = ui.col();
        ui.pad(content, 16, 6);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        content.addView(ui.text("方案作用域", 19, Ui.INK, true));
        ui.gap(content, 6);
        content.addView(ui.text("自定义音乐 / 视频 / 桌面方案适用的 App；未自定义时沿用内置识别名单。", 13, Ui.MUTED, false));
        ui.gap(content, 10);
        cards = ui.col();
        content.addView(cards);
        ui.gap(content, 12);
        content.addView(ui.text("优先级：小米 AI 眼镜专属触控 > 自动切换关闭时的手动方案 > 系统桌面（无音乐会话）> 音乐作用域 > 视频作用域 > 桌面自定义作用域 > 后台音乐会话 > 视频回退。同一 App 加入多个作用域时按此优先级生效。\n桌面方案在桌面且没有音乐会话（播放或暂停）时生效；暂停音乐后仍可用手势恢复播放，清理音乐后台/通知后回到桌面方案。",
                12, Ui.MUTED, false));
    }

    @Override protected void onResume() {
        super.onResume();
        renderCards();
    }

    private void renderCards() {
        if (cards == null) return;
        cards.removeAllViews();
        for (GestureSchemes.Scene scene : new GestureSchemes.Scene[]{
                GestureSchemes.Scene.MUSIC, GestureSchemes.Scene.SHORT_VIDEO, GestureSchemes.Scene.DESKTOP}) {
            LinearLayout card = ui.col();
            ui.pad(card, 16, 13);
            ui.click(card, () -> startActivity(new Intent(this, SchemeScopeAppsActivity.class)
                    .putExtra(SchemeScopeAppsActivity.EXTRA_SCENE, scene.name())), Ui.WHITE, 16);
            card.addView(ui.text(scene.label, 18, Ui.INK, true));
            ui.gap(card, 3);
            card.addView(ui.text(scene.condition, 13, Ui.MUTED, false));
            ui.gap(card, 5);
            card.addView(ui.text(SchemeScope.summary(this, scene), 13, Ui.GREEN, true));
            ui.gap(card, 5);
            card.addView(ui.text("选择适用 App  ›", 13, Ui.GREEN, true));
            cards.addView(card);
            ui.gap(cards, 8);
        }
    }
}