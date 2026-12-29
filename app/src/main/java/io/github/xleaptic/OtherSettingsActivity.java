package io.github.xleaptic;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.List;

/**
 * 「权限与保活」子页：纯手机无障碍/电池优化/自启动/通知权限引导、实时状态刷新、
 * 后台保活与 1 小时同步排程状态，以及可选的 ADB 无障碍自愈入口。
 */
public final class OtherSettingsActivity extends Activity {
    private static final long STATUS_REFRESH_MS = 1500L;
    private static final int REQUEST_POST_NOTIFICATIONS = 731;
    /** 状态 chip：wrap_content 宽度 + 最小宽度，保证短状态也有稳定宽度、状态文字单行完整显示。 */
    private static final int STATUS_CHIP_MIN_WIDTH_DP = 64;
    private static final int STATUS_CHIP_PAD_DP = 10;

    private Ui ui;
    private ThemedSwitch hideRecents, selfHealSwitch;
    private ThemedSwitch guardSwitch, backgroundSyncSwitch;
    private TextView guideTitle, guideDetail;
    private Button nextButton;
    private TextView keepAliveValue, batteryValue, notificationValue, autostartValue,
            accessibilityValue, notificationListenerValue, backgroundSyncValue,
            selfHealStatus, appListValue;
    private boolean updating, resumed;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable statusTicker = new Runnable() {
        @Override public void run() {
            if (!resumed || isDestroyed()) return;
            updateStatuses();
            main.postDelayed(this, STATUS_REFRESH_MS);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ThemeEngine.apply(this);
        ui = new Ui(this);

        LinearLayout root = ui.col();
        root.setBackgroundColor(Ui.BG);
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
        TextView back = ui.text("‹ 我的", 15, Ui.PRIMARY, true);
        ui.pad(back, 8, 8);
        back.setOnClickListener(v -> finish());
        heading.addView(back);
        TextView title = ui.text("权限与保活", 18, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        ui.flex(heading, title);
        TextView spacer = ui.text("‹ 我的", 15, Ui.PRIMARY, true);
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

        buildGuideCard(content);
        buildCorePermissionsCard(content);
        buildKeepAliveStatusCard(content);
        buildOtherPermissionsCard(content);
        buildAdvancedAdbCard(content);

        ui.gap(content, 12);
        content.addView(ui.text("权限与保活在这里统一管理；手势方案、动作映射与同步开关不在本页改动。",
                13, Ui.TEXT2, false));
        ui.gap(content, 20);
        updateStatuses();
    }

    private void buildGuideCard(LinearLayout content) {
        LinearLayout hero = ui.col();
        hero.setBackground(ui.shape(Ui.PRIMARY_CONTAINER, ui.cardR()));
        ui.pad(hero, 18, 16);
        guideTitle = ui.text("", 17, Ui.ON_PRIMARY_CONTAINER, true);
        hero.addView(guideTitle);
        ui.gap(hero, 6);
        guideDetail = ui.text("", 13, Ui.ON_PRIMARY_CONTAINER_2, false);
        hero.addView(guideDetail);
        ui.gap(hero, 12);
        nextButton = ui.button("去开启无障碍", true, this::runNextGuideStep);
        hero.addView(nextButton);
        ui.gap(hero, 10);
        hero.addView(ui.text("纯手机手动引导：仅跳转系统设置由你确认，不需要电脑 ADB 或 Shizuku。",
                12, Ui.ON_PRIMARY_CONTAINER_2, false));
        content.addView(hero);
    }

    private void buildCorePermissionsCard(LinearLayout content) {
        ui.section(content, "保活引导");
        LinearLayout card = ui.card();
        content.addView(card);

        accessibilityValue = statusRow(card, "无障碍服务",
                "跨应用点按、滑屏与前台识别；系统列表中显示「" + getString(R.string.ring_control_label) + "」",
                "未开启", "去设置",
                () -> launchTargets(KeepAliveGuide.accessibilityChain()), this::showAccessibilityGuide);

        divider(card);
        batteryValue = statusRow(card, "电池优化白名单",
                "设为「不优化」，减少息屏断连与定时任务延迟",
                "未豁免", "去设置",
                () -> launchTargets(KeepAliveGuide.batteryChain()), this::showBatteryGuide);

        divider(card);
        autostartValue = statusRow(card, "自启动 / 后台运行",
                isXiaomiDevice() ? "HyperOS / MIUI 不开放自启动状态查询，请手动允许" : "系统不开放自启动状态查询，请手动允许",
                KeepAliveGuide.AUTOSTART_UNKNOWN_VALUE, "去设置",
                () -> launchTargets(KeepAliveGuide.autostartChain(isXiaomiDevice())), this::showAutostartGuide);
        autostartValue.setTextColor(Ui.WARNING);

        divider(card);
        notificationValue = statusRow(card, "通知权限",
                "显示前台服务提醒（与下方「通知使用权」不同）",
                "未允许", "去设置",
                this::openNotificationPermission, this::showNotificationGuide);
    }

    private void buildKeepAliveStatusCard(LinearLayout content) {
        ui.section(content, "后台保活与排程");
        LinearLayout card = ui.card();
        content.addView(card);

        guardSwitch = new ThemedSwitch(this);
        guardSwitch.setContentDescription("手势前台守护开关");
        guardSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updating) return;
            onGuardSwitchChanged(checked);
        });
        keepAliveValue = statusSwitchRow(card, "手势前台守护",
                "手势保活开启时维持蓝牙连接与重连（单进程心跳）",
                "未开启", guardSwitch,
                () -> { if (!updating) guardSwitch.setChecked(!guardSwitch.isChecked()); });

        divider(card);
        backgroundSyncSwitch = new ThemedSwitch(this);
        backgroundSyncSwitch.setContentDescription("后台同步排程开关");
        backgroundSyncSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updating) return;
            onBackgroundSyncSwitchChanged(checked);
        });
        backgroundSyncValue = statusSwitchRow(card, "后台同步排程",
                KeepAliveGuide.BACKGROUND_SYNC_SUB,
                "未开启", backgroundSyncSwitch,
                () -> { if (!updating) backgroundSyncSwitch.setChecked(!backgroundSyncSwitch.isChecked()); });

        divider(card);
        hideRecents = new ThemedSwitch(this);
        hideRecents.setOnCheckedChangeListener((button, checked) -> {
            if (updating) return;
            RecentsPreference.setHidden(this, checked);
            updateStatuses();
        });
        switchRow(card, "隐藏后台卡片", KeepAliveGuide.RECENTS_SUB, hideRecents,
                () -> { if (!updating) hideRecents.setChecked(!hideRecents.isChecked()); });
    }

    private void buildOtherPermissionsCard(LinearLayout content) {
        ui.section(content, "其他权限");
        LinearLayout card = ui.card();
        content.addView(card);

        notificationListenerValue = statusRow(card, "通知使用权",
                "识别音乐 / 视频播放状态（媒体会话权限）",
                "未开启", "去设置",
                () -> launchTargets(KeepAliveGuide.notificationListenerChain()),
                () -> Ui.dialog(this)
                        .setTitle("通知使用权")
                        .setMessage("用于读取音乐/视频播放会话状态，与系统「通知权限」不同。请在列表中找到本应用并开启。")
                        .setPositiveButton("去设置", (d, w) ->
                                launchTargets(KeepAliveGuide.notificationListenerChain()))
                        .setNegativeButton("取消", null)
                        .show());

        divider(card);
        appListValue = statusRow(card, "授权应用列表",
                "用于方案作用域与打开指定应用；MIUI 隐私开关需在应用信息中检查",
                "已授权", "应用信息",
                () -> launchTargets(KeepAliveGuide.appDetailsChain()), this::showAppListAuthorization);
    }

    private void buildAdvancedAdbCard(LinearLayout content) {
        ui.section(content, "进阶（可选 · 需电脑 ADB）");
        LinearLayout card = ui.card();
        content.addView(card);

        selfHealSwitch = new ThemedSwitch(this);
        selfHealSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!updating) onSelfHealToggled(checked);
        });
        selfHealStatus = switchRow(card, "无障碍自愈（非纯手机）",
                "默认关闭；仅在已获 WRITE_SECURE_SETTINGS 时写回无障碍设置", selfHealSwitch,
                () -> { if (!updating) selfHealSwitch.setChecked(!selfHealSwitch.isChecked()); });

        ui.gap(card, 10);
        Button info = ui.button("查看 ADB 授权方法", false, this::showSelfHealInfo);
        card.addView(info);
        ui.gap(card, 8);
        card.addView(ui.text("无电脑 ADB 或未授权时无法静默重开无障碍；本应用未接入 Shizuku，请使用上方手动开启引导。",
                12, Ui.TEXT2, false));
    }

    /**
     * 右侧状态 chip：胶囊底色保留；wrap_content 宽度 + 最小宽度、单行不截断，
     * 保证「已授权 / 未授权 / 需手动确认 / 运行中 / 未开启」等状态完整横向显示。
     */
    private TextView statusChip(String value) {
        TextView chip = ui.text(value, 13, Ui.TEXT2, true);
        chip.setSingleLine(true);
        chip.setEllipsize(null);
        chip.setGravity(Gravity.CENTER);
        chip.setMinWidth(ui.dp(STATUS_CHIP_MIN_WIDTH_DP));
        chip.setMinimumWidth(ui.dp(STATUS_CHIP_MIN_WIDTH_DP));
        chip.setBackground(ui.shape(Ui.CARD2, ui.rowR()));
        ui.pad(chip, STATUS_CHIP_PAD_DP, 3);
        return chip;
    }

    /**
     * 左侧标题与说明：靠左完整显示（标题不再单行截断、说明保持换行），不改变既有文案与字号层级。
     */
    private LinearLayout statusLeftColumn(String title, String sub, Runnable guideAction) {
        return statusLeftColumn(title, ui.text(sub, 12, Ui.TEXT2, false), guideAction);
    }

    private LinearLayout statusLeftColumn(String title, TextView subView, Runnable guideAction) {
        LinearLayout left = ui.col();
        left.setGravity(Gravity.START);
        left.addView(ui.text(title, 15, Ui.TEXT, false));
        ui.gap(left, 3);
        left.addView(subView);
        if (guideAction != null) ui.click(left, guideAction, Ui.CARD, ui.rowR());
        return left;
    }

    /** 右侧统一容器：状态 chip → 去设置 / 应用信息按钮 → 开关，水平排列并整体右对齐。 */
    private LinearLayout rightGroup() {
        LinearLayout right = ui.row();
        right.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        return right;
    }

    /** 右侧容器整体靠右；左侧列按权重占满剩余宽度，保证标题说明完整显示。 */
    private void addRightGroup(LinearLayout row, LinearLayout right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = ui.dp(10);
        row.addView(right, lp);
    }

    private TextView statusRow(LinearLayout parent, String title, String sub, String initialValue,
                               String buttonLabel, Runnable directAction, Runnable guideAction) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 10);
        ui.flex(row, statusLeftColumn(title, sub, guideAction));

        LinearLayout right = rightGroup();
        TextView value = statusChip(initialValue);
        right.addView(value, new LinearLayout.LayoutParams(-2, -2));
        if (buttonLabel != null && directAction != null) {
            ui.gap(right, 8);
            Button go = ui.pill(buttonLabel, Ui.PRIMARY_CONTAINER, Ui.ON_PRIMARY_CONTAINER, directAction);
            go.setContentDescription(title + "：" + buttonLabel);
            right.addView(go);
        }
        addRightGroup(row, right);
        parent.addView(row);
        return value;
    }

    /** 状态 chip + 手动开关同一行右对齐（手势前台守护 / 后台同步排程）；开关启停与持久化接入现有设置。 */
    private TextView statusSwitchRow(LinearLayout parent, String title, String sub, String initialValue,
                                     ThemedSwitch sw, Runnable rowClick) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 10);
        if (rowClick != null) ui.click(row, rowClick, Ui.CARD, ui.rowR());
        ui.flex(row, statusLeftColumn(title, sub, null));

        LinearLayout right = rightGroup();
        TextView value = statusChip(initialValue);
        right.addView(value, new LinearLayout.LayoutParams(-2, -2));
        ui.gap(right, 8);
        right.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        addRightGroup(row, right);
        parent.addView(row);
        return value;
    }

    /** 手势前台守护手动开关：持久化偏好并立即启停守护/看门狗；关闭后所有自动触发点都不再拉起守护。 */
    private void onGuardSwitchChanged(boolean checked) {
        if (updating) return;
        GestureKeepAliveService.setGuardEnabled(this, checked);
        GestureKeepAliveService.sync(this);
        updateStatuses();
    }

    /** 后台同步排程手动开关：复用既有后台同步设置，开注册约 1 小时周期、关取消排程。 */
    private void onBackgroundSyncSwitchChanged(boolean checked) {
        if (updating) return;
        SyncSettings syncSettings = new SyncSettings(this);
        String ring = syncSettings.ring();
        if (ring.isEmpty()) {
            setSwitchQuietly(backgroundSyncSwitch, false);
            toast("请先连接戒指");
            updateStatuses();
            return;
        }
        if (!syncSettings.setCollects(ring, checked)) {
            setSwitchQuietly(backgroundSyncSwitch, !checked);
            toast("无法保存后台同步设置");
            updateStatuses();
            return;
        }
        SyncJobs.reconcile(this, syncSettings);
        SyncJobs.requestExports(this, syncSettings, ring);
        updateStatuses();
    }

    private void setSwitchQuietly(ThemedSwitch sw, boolean checked) {
        if (sw == null) return;
        boolean previous = updating;
        updating = true;
        sw.setChecked(checked, false);
        updating = previous;
    }

    /** 纯开关行（隐藏后台卡片 / 无障碍自愈）：左侧标题说明靠左完整显示，右侧开关右对齐。 */
    private TextView switchRow(LinearLayout parent, String title, String sub, ThemedSwitch sw, Runnable rowClick) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 10);
        ui.click(row, rowClick, Ui.CARD, ui.rowR());
        TextView subView = ui.text(sub, 12, Ui.TEXT2, false);
        ui.flex(row, statusLeftColumn(title, subView, null));

        LinearLayout right = rightGroup();
        right.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        addRightGroup(row, right);
        parent.addView(row);
        return subView;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1)));
        lp.topMargin = ui.dp(2);
        lp.bottomMargin = ui.dp(2);
        parent.addView(line, lp);
    }

    @Override protected void onResume() {
        super.onResume();
        if (ThemeEngine.ensure(this)) return;
        resumed = true;
        RecentsPreference.apply(this);
        updateStatuses();
        main.removeCallbacks(statusTicker);
        main.postDelayed(statusTicker, STATUS_REFRESH_MS);
    }

    @Override protected void onPause() {
        resumed = false;
        main.removeCallbacks(statusTicker);
        super.onPause();
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(statusTicker);
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) updateStatuses();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_POST_NOTIFICATIONS) updateStatuses();
    }

    private void updateStatuses() {
        if (isDestroyed()) return;
        SyncSettings syncSettings = new SyncSettings(this);
        boolean guardEnabled = GestureKeepAliveService.guardEnabled(this);
        boolean backgroundSync = syncSettings.collects(syncSettings.ring());
        updating = true;
        if (hideRecents != null) {
            boolean hidden = RecentsPreference.isHidden(this);
            hideRecents.setChecked(hidden);
            hideRecents.setContentDescription("隐藏后台卡片：" + KeepAliveGuide.recentsValue(hidden));
        }
        if (selfHealSwitch != null) {
            selfHealSwitch.setChecked(AccessibilitySelfHeal.isUserEnabled(this));
        }
        if (guardSwitch != null) guardSwitch.setChecked(guardEnabled, false);
        if (backgroundSyncSwitch != null) backgroundSyncSwitch.setChecked(backgroundSync, false);
        updating = false;

        boolean a11y = AccessibilitySelfHeal.isAccessibilityEnabled(this);
        boolean battery = isBatteryIgnored();
        boolean notifications = areNotificationsAllowed();
        boolean wanted = GestureKeepAliveService.wanted(this);
        boolean running = wanted && GestureKeepAliveService.heartbeatFresh(this);
        boolean listener = MediaState.get(this).hasNotificationAccess();

        KeepAliveGuide.Snapshot snapshot = new KeepAliveGuide.Snapshot(a11y, battery, notifications,
                listener, wanted, running, backgroundSync);
        KeepAliveGuide.Summary summary = KeepAliveGuide.summary(snapshot);

        if (guideTitle != null) guideTitle.setText(KeepAliveGuide.summaryTitle(summary));
        if (guideDetail != null) guideDetail.setText(KeepAliveGuide.summaryDetail(summary, snapshot));
        if (nextButton != null) {
            nextButton.setText(KeepAliveGuide.nextButtonLabel(summary));
            ui.enable(nextButton, summary.nextPurpose != null);
        }

        setStatus(accessibilityValue, a11y ? "已开启" : "未开启", a11y);
        setStatus(batteryValue, battery ? "已豁免" : "未豁免", battery);
        setStatus(notificationValue, notifications ? "已允许" : "未允许", notifications);
        if (autostartValue != null) {
            autostartValue.setText(KeepAliveGuide.AUTOSTART_UNKNOWN_VALUE);
            autostartValue.setTextColor(Ui.WARNING);
        }
        setStatus(keepAliveValue, KeepAliveGuide.keepAliveValue(wanted, running), running);
        setStatus(backgroundSyncValue, KeepAliveGuide.backgroundSyncValue(backgroundSync), backgroundSync);
        setStatus(notificationListenerValue, listener ? "已开启" : "未开启", listener);
        boolean appListGranted = isAppListGranted();
        setStatus(appListValue, appListGranted ? "已授权" : "需授权", appListGranted);

        if (selfHealStatus != null) {
            boolean on = AccessibilitySelfHeal.isUserEnabled(this);
            boolean granted = AccessibilitySelfHeal.hasWriteSecureSettings(this);
            selfHealStatus.setText((on ? "已开启" : "已关闭") + " · "
                    + (granted ? "WRITE_SECURE_SETTINGS 已授权" : "未获 WRITE_SECURE_SETTINGS（需 ADB）"));
        }
    }

    private void setStatus(TextView view, String text, boolean good) {
        if (view == null) return;
        view.setText(text);
        view.setTextColor(good ? Ui.PRIMARY : Ui.TEXT2);
    }

    private boolean isBatteryIgnored() {
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean areNotificationsAllowed() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        boolean managerEnabled = nm != null && nm.areNotificationsEnabled();
        boolean runtimeGranted = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        return KeepAliveGuide.notificationsAllowed(Build.VERSION.SDK_INT, managerEnabled, runtimeGranted);
    }

    private boolean isXiaomiDevice() {
        String version = systemProperty("ro.mi.os.version.name");
        if (version.isEmpty()) version = systemProperty("ro.miui.ui.version.name");
        return KeepAliveGuide.isXiaomi(Build.MANUFACTURER, Build.BRAND, version);
    }

    private static String systemProperty(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object value = get.invoke(null, key, "");
            return value == null ? "" : value.toString();
        } catch (Exception | LinkageError e) {
            return "";
        }
    }

    private void runNextGuideStep() {
        KeepAliveGuide.Snapshot s = new KeepAliveGuide.Snapshot(
                AccessibilitySelfHeal.isAccessibilityEnabled(this), isBatteryIgnored(),
                areNotificationsAllowed(), false, false, false, false);
        KeepAliveGuide.Summary summary = KeepAliveGuide.summary(s);
        if (summary.nextPurpose == null) {
            updateStatuses();
            return;
        }
        if (summary.nextPurpose == KeepAliveGuide.Purpose.ACCESSIBILITY) {
            launchTargets(KeepAliveGuide.accessibilityChain());
        } else if (summary.nextPurpose == KeepAliveGuide.Purpose.BATTERY) {
            launchTargets(KeepAliveGuide.batteryChain());
        } else {
            openNotificationPermission();
        }
    }

    private void openNotificationPermission() {
        boolean runtimeGranted = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        if (KeepAliveGuide.shouldRequestNotificationPermission(Build.VERSION.SDK_INT, runtimeGranted)) {
            try {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_POST_NOTIFICATIONS);
                return;
            } catch (RuntimeException ignored) { /* fall through to notification settings */ }
        }
        launchTargets(KeepAliveGuide.notificationSettingsChain());
    }

    private void launchTargets(List<KeepAliveGuide.Target> targets) {
        for (KeepAliveGuide.Target t : targets) {
            try {
                Intent intent = t.action == null ? new Intent() : new Intent(t.action);
                if (t.packageName != null && t.className != null) {
                    intent.setComponent(new ComponentName(t.packageName, t.className));
                }
                if (t.packageUri) intent.setData(Uri.parse("package:" + getPackageName()));
                if (t.appPackageExtra) intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(intent);
                return;
            } catch (RuntimeException ignored) {
                // ActivityNotFoundException / SecurityException 等：继续尝试下一条公开回退路径。
            }
        }
        toast("未找到可用的系统设置页，请从系统设置手动进入应用信息");
    }

    private void showAccessibilityGuide() {
        String label = getString(R.string.ring_control_label);
        Ui.dialog(this)
                .setTitle("手动开启无障碍")
                .setMessage("1. 进入系统「无障碍」设置。\n2. 在「已下载的应用 / 服务」中找到「" + label + "」。\n3. 打开开关并确认允许。\n\n无 ADB / Shizuku 时应用无法静默开启无障碍；返回本页后状态会自动刷新。")
                .setPositiveButton("去无障碍设置", (d, w) -> launchTargets(KeepAliveGuide.accessibilityChain()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showBatteryGuide() {
        AlertDialog.Builder b = Ui.dialog(this)
                .setTitle("电池优化设为「不优化」")
                .setMessage("1. 进入「电池优化」列表（如只显示部分应用，请切换到「全部应用」）。\n2. 找到本应用并选择「不优化」。\n3. HyperOS / MIUI 若息屏后仍断连，可再点「省电策略」把本应用设为「无限制」。")
                .setPositiveButton("去电池优化", (d, w) -> launchTargets(KeepAliveGuide.batteryChain()))
                .setNegativeButton("取消", null);
        if (isXiaomiDevice()) {
            b.setNeutralButton("省电策略", (d, w) -> launchTargets(KeepAliveGuide.miuiBatterySaverChain()));
        }
        b.show();
    }

    private void showAutostartGuide() {
        if (isXiaomiDevice()) {
            Ui.dialog(this)
                    .setTitle("HyperOS / MIUI 自启动与后台")
                    .setMessage("系统不开放自启动状态查询，所以这里只显示「需手动确认」，不虚报已开启。\n\n"
                            + "建议确认：\n1. 自启动管理中允许本应用。\n2. 省电策略将本应用设为「无限制」。\n"
                            + "3. 最近任务中长按本应用卡片加锁（如当前版本支持）。\n\n卡片加锁与「隐藏后台卡片」不同；系统强制停止后仍可能终止服务。")
                    .setPositiveButton("自启动管理", (d, w) ->
                            launchTargets(KeepAliveGuide.autostartChain(true)))
                    .setNeutralButton("省电策略", (d, w) ->
                            launchTargets(KeepAliveGuide.miuiBatterySaverChain()))
                    .setNegativeButton("关闭", null)
                    .show();
        } else {
            Ui.dialog(this)
                    .setTitle("后台运行设置")
                    .setMessage("请在应用信息中允许后台运行，并将省电策略设为不限制。自启动状态系统不提供查询接口。")
                    .setPositiveButton("应用信息", (d, w) -> launchTargets(KeepAliveGuide.appDetailsChain()))
                    .setNegativeButton("取消", null)
                    .show();
        }
    }

    private void showNotificationGuide() {
        boolean runtimeGranted = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        boolean canPrompt = KeepAliveGuide.shouldRequestNotificationPermission(Build.VERSION.SDK_INT, runtimeGranted);
        AlertDialog.Builder b = Ui.dialog(this)
                .setTitle("允许系统通知")
                .setMessage("通知权限用于显示前台保活服务提醒；关闭时服务仍可能运行，但通知栏不显示提醒。它与媒体识别所需的「通知使用权」不同。")
                .setPositiveButton(canPrompt ? "允许通知" : "通知设置",
                        (d, w) -> { if (canPrompt) openNotificationPermission(); else launchTargets(KeepAliveGuide.notificationSettingsChain()); })
                .setNegativeButton("取消", null);
        if (canPrompt) {
            b.setNeutralButton("通知设置", (d, w) -> launchTargets(KeepAliveGuide.notificationSettingsChain()));
        }
        b.show();
    }

    private void onSelfHealToggled(boolean checked) {
        if (updating) return;
        if (!checked) {
            AccessibilitySelfHeal.setUserEnabled(this, false);
            updateStatuses();
            toast("无障碍自愈已关闭");
            return;
        }
        if (AccessibilitySelfHeal.hasWriteSecureSettings(this)) {
            AccessibilitySelfHeal.setUserEnabled(this, true);
            updateStatuses();
            toast("无障碍自愈已开启");
            return;
        }
        AccessibilitySelfHeal.setUserEnabled(this, false);
        updateStatuses();
        Ui.dialog(this)
                .setTitle("此功能需要电脑 ADB 授权")
                .setMessage("无 ADB / Shizuku 的纯手机环境无法使用无障碍自愈，请用上方「无障碍服务 → 去设置」手动开启。\n\n"
                        + "若你有一台电脑，可执行一次以下命令授予 WRITE_SECURE_SETTINGS（不需要 root）：\n\n"
                        + "adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS\n\n"
                        + "完成后点击「已授权，重试」开启开关。")
                .setPositiveButton("已授权，重试", (dialog, which) -> {
                    if (AccessibilitySelfHeal.hasWriteSecureSettings(this)) {
                        AccessibilitySelfHeal.setUserEnabled(this, true);
                        updateStatuses();
                        toast("无障碍自愈已开启");
                    } else {
                        updateStatuses();
                        toast("尚未检测到授权，开关保持关闭");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean isAppListGranted() {
        try {
            return getPackageManager().checkPermission(android.Manifest.permission.QUERY_ALL_PACKAGES, getPackageName())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void showAppListAuthorization() {
        boolean granted = isAppListGranted();
        Ui.dialog(this)
                .setTitle("授权应用列表")
                .setMessage("「方案作用域」和「打开指定应用」需要读取手机已安装应用列表，才能显示应用名称并让用户搜索选择。\n\n"
                        + "本应用已声明 QUERY_ALL_PACKAGES 权限。如果 MIUI / HyperOS 在隐私权限中关闭了「获取应用列表」，"
                        + "请点「应用信息」到权限管理中允许。上方状态只检测声明权限，不保证 MIUI 隐私开关已放行。\n\n"
                        + "当前声明权限检查：" + (granted ? "已声明/已授予" : "未授予"))
                .setPositiveButton("应用信息", (dialog, which) ->
                        launchTargets(KeepAliveGuide.appDetailsChain()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showSelfHealInfo() {
        Ui.dialog(this)
                .setTitle("无障碍自愈授权说明（非纯手机）")
                .setMessage("该开关默认关闭，属于可选的电脑 ADB 方案，不属于纯手机保活。\n\n"
                        + "开启且已获得 WRITE_SECURE_SETTINGS 时，后台前台服务或低频看门狗发现无障碍被系统关闭，"
                        + "会把戒指手势服务写回 enabled_accessibility_services 并设置 accessibility_enabled=1 触发系统重绑。\n\n"
                        + "ADB 一次性授权命令：\n"
                        + "adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS\n\n"
                        + "本应用未接入 Shizuku，也不使用 root。未获授权或纯手机使用时请手动在系统无障碍设置中开启。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void toast(String text) {
        if (!isDestroyed()) android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show();
    }
}
