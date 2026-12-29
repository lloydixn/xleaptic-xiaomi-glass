package io.github.xleaptic;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 定时关闭同步：夜间省电模式、充电时暂停。
 * 夜间省电模式在窗口内停止自动同步并断开手势保活长连；窗口结束按用户原开关恢复。
 * 夜间窗口用一条 12:00 → 次日 12:00 的双端点滑轨设置。
 * 不改后台 1 小时 / 前台 30 分钟间隔，也不改息屏长连优先级。
 */
public final class SyncScheduleActivity extends Activity {
    private Ui ui;
    private SyncScheduleSettings schedule;
    private TextView nightSummary;
    private TextView nightStartLabel;
    private TextView nightEndLabel;
    private NightRangeBar rangeBar;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ThemeEngine.apply(this);
        ui = new Ui(this);
        schedule = new SyncScheduleSettings(this);

        String scheme = UiScheme.get(this);
        boolean schemeA = UiScheme.A.equals(scheme);
        boolean schemeC = UiScheme.C.equals(scheme);
        boolean alt = schemeA || schemeC;
        boolean dark = Ui.DARK;
        // A/C accents and card colours match GestureSchemeAppearance; main keeps theme tokens.
        int accent = schemeA ? 0xff0f766e : schemeC ? 0xffff6900 : Ui.PRIMARY;
        int pageBg = !alt ? Ui.BG
                : dark ? (schemeA ? 0xff101614 : 0xff121318) : (schemeA ? 0xfff3f5f1 : 0xfff2f3f7);
        int cardBg = !alt ? Ui.CARD
                : dark ? (schemeA ? 0xff1a221e : 0xff1c1e26) : 0xffffffff;
        int radius = schemeA ? 24 : schemeC ? 20 : (ui.APPLE ? 20 : 24);

        LinearLayout root = ui.col();
        root.setBackgroundColor(pageBg);
        GlassBackground.applyPageBackground(root, this);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        LinearLayout heading = ui.row();
        ui.pad(heading, 12, 10);
        TextView back = ui.text("‹ 我的", 15, accent, true);
        ui.pad(back, 8, 8);
        back.setOnClickListener(v -> finish());
        heading.addView(back);
        TextView title = ui.text("定时关闭同步", 18, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        ui.flex(heading, title);
        TextView spacer = ui.text("‹ 我的", 15, accent, true);
        spacer.setAlpha(0f);
        heading.addView(spacer);
        root.addView(heading);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = ui.col();
        ui.pad(content, 16, 6);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        content.addView(ui.text(
                "当前间隔（代码常量，本页不改）：后台采集每 1 小时；前台自动同步最多每 30 分钟一次。",
                13, Ui.TEXT2, false));
        ui.gap(content, 12);

        LinearLayout nightCard = card(cardBg, radius);
        ThemedSwitch nightSw = new ThemedSwitch(this);
        nightSw.setChecked(schedule.nightPauseEnabled());
        nightSw.setOnCheckedChangeListener((b, checked) -> {
            schedule.setNightPauseEnabled(checked);
            SyncScheduleAlarms.scheduleNext(this);
            NightPowerSaving.apply(this);
            refreshLabels();
        });
        switchRow(nightCard, "夜间省电模式",
                "窗口内停止自动同步并断开手势保活长连；窗口结束按原开关恢复",
                nightSw);

        nightSummary = ui.text("", 14, Ui.TEXT, true);
        ui.pad(nightSummary, 10, 8);
        nightCard.addView(nightSummary);

        LinearLayout ends = ui.row();
        ui.pad(ends, 10, 0);
        nightStartLabel = ui.text("", 13, accent, true);
        nightEndLabel = ui.text("", 13, accent, true);
        nightEndLabel.setGravity(Gravity.END);
        ends.addView(nightStartLabel, new LinearLayout.LayoutParams(0, -2, 1));
        ends.addView(nightEndLabel, new LinearLayout.LayoutParams(0, -2, 1));
        nightCard.addView(ends);

        rangeBar = new NightRangeBar(this, schedule.nightStartAxis(), schedule.nightEndAxis());
        rangeBar.setColors(accent, Ui.CARD2, Ui.ON_PRIMARY);
        rangeBar.setContentDescription("夜间窗口，12:00 到次日 12:00");
        LinearLayout barWrap = ui.col();
        ui.pad(barWrap, 6, 0);
        barWrap.addView(rangeBar, new LinearLayout.LayoutParams(-1, -2));
        nightCard.addView(barWrap);

        LinearLayout ticks = ui.row();
        ui.pad(ticks, 10, 0);
        TextView t0 = ui.text("12:00", 11, Ui.TEXT3, false);
        TextView t1 = ui.text("00:00", 11, Ui.TEXT3, false);
        t1.setGravity(Gravity.CENTER);
        TextView t2 = ui.text("次日 12:00", 11, Ui.TEXT3, false);
        t2.setGravity(Gravity.END);
        ticks.addView(t0, new LinearLayout.LayoutParams(0, -2, 1));
        ticks.addView(t1, new LinearLayout.LayoutParams(0, -2, 1));
        ticks.addView(t2, new LinearLayout.LayoutParams(0, -2, 1));
        nightCard.addView(ticks);
        ui.gap(nightCard, 8);

        rangeBar.setListener((start, end, finished) -> {
            showRange(start, end);
            if (finished) {
                schedule.setNightWindowAxis(start, end);
                rangeBar.setRange(schedule.nightStartAxis(), schedule.nightEndAxis());
                SyncScheduleAlarms.scheduleNext(this);
                NightPowerSaving.apply(this);
                refreshLabels();
            }
        });
        content.addView(nightCard);
        ui.gap(content, 12);

        LinearLayout chargeCard = card(cardBg, radius);
        ThemedSwitch chargeSw = new ThemedSwitch(this);
        chargeSw.setChecked(schedule.pauseWhenCharging());
        chargeSw.setOnCheckedChangeListener((b, checked) -> {
            schedule.setPauseWhenCharging(checked);
            SyncJobs.reconcile(this, SyncRuntime.get(this).settings);
            refreshLabels();
        });
        switchRow(chargeCard, "充电时关闭同步",
                "戒指上报充电中时暂停后台采集；拔出后按总开关恢复",
                chargeSw);
        content.addView(chargeCard);
        ui.gap(content, 16);
        content.addView(ui.text(
                "夜间省电模式：在设定的夜间窗口内停止自动同步（后台小时采集与前台自动同步），"
                        + "并断开手势保活长连接；窗口结束时，若你原先开启了保活与同步，会按原开关恢复。"
                        + "窗口之外（含非夜间的息屏）手势连接与同步保持原样，不改息屏长连优先级。"
                        + "手动同步不受此模式拦截。充电暂停开关独立生效。",
                12, Ui.TEXT3, false));
        ui.gap(content, 10);
        content.addView(ui.text(
                "拖动两端设置夜间窗口，范围 12:00 至次日 12:00，按整点吸附。开始与结束至少间隔 1 小时。"
                        + "默认 23:00–次日 07:00。",
                12, Ui.TEXT3, false));
        ui.gap(content, 20);
        refreshLabels();
        SyncScheduleAlarms.scheduleNext(this);
        NightPowerSaving.apply(this);
    }

    private void refreshLabels() {
        showRange(schedule.nightStartAxis(), schedule.nightEndAxis());
        rangeBar.setRange(schedule.nightStartAxis(), schedule.nightEndAxis());
    }

    private void showRange(int start, int end) {
        String s = SyncScheduleSettings.axisLabel(start);
        String e = SyncScheduleSettings.axisLabel(end);
        nightSummary.setText("夜间窗口 " + s + "–" + e
                + (schedule.nightPauseEnabled() ? "" : "（夜间省电模式未开启）"));
        nightStartLabel.setText("开始 " + s);
        nightEndLabel.setText("结束 " + e);
    }

    private LinearLayout card(int color, int radius) {
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(color, radius));
        ui.pad(card, 6, 4);
        return card;
    }

    private void switchRow(LinearLayout parent, String title, String sub, ThemedSwitch sw) {
        LinearLayout row = ui.row();
        ui.pad(row, 10, 10);
        LinearLayout main = ui.col();
        main.addView(ui.text(title, 15, Ui.TEXT, true));
        if (sub != null && !sub.isEmpty()) {
            ui.gap(main, 2);
            main.addView(ui.text(sub, 12, Ui.TEXT2, false));
        }
        ui.flex(row, main);
        row.addView(sw);
        parent.addView(row);
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        parent.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1))));
    }
}
