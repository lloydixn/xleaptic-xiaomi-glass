package io.github.xleaptic;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** 独立「其他设置」页：隐藏后台卡片、后台保活状态、通知使用权、无障碍服务与自愈、应用列表授权。 */
public final class OtherSettingsActivity extends Activity {
    private Ui ui;
    private Switch hideRecents, selfHealSwitch;
    private TextView keepAliveValue, notificationValue, accessibilityValue, selfHealStatus, appListValue;
    private boolean updating;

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

        content.addView(ui.text("其他设置", 19, Ui.INK, true));
        ui.gap(content, 8);

        // 隐藏后台卡片
        LinearLayout hideRow = ui.row();
        ui.pad(hideRow, 12, 9);
        ui.click(hideRow, () -> hideRecents.setChecked(!hideRecents.isChecked()), Ui.PALE, 12);
        LinearLayout hideText = ui.col();
        hideText.addView(ui.text("隐藏后台卡片", 15, Ui.INK, false));
        hideText.addView(ui.text("隐藏最近任务卡片，避免被划掉", 12, Ui.MUTED, false));
        ui.flex(hideRow, hideText);
        hideRecents = new Switch(this);
        hideRecents.setChecked(RecentsPreference.isHidden(this));
        hideRecents.setOnCheckedChangeListener((button, checked) -> RecentsPreference.setHidden(this, checked));
        hideRow.addView(hideRecents);
        content.addView(hideRow);
        ui.gap(content, 6);

        // 后台保活状态
        keepAliveValue = row(content, "后台保活", "单进程 · 低开销心跳", "运行中", null);
        // 通知使用权
        notificationValue = row(content, "通知使用权", "识别音乐 / 视频播放状态", "已开启",
                () -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        // 无障碍服务
        accessibilityValue = row(content, "无障碍服务", "跨应用点按、滑屏与前台识别", "已开启",
                () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        // 授权应用列表
        appListValue = row(content, "授权应用列表", "允许读取已安装应用，用于方案作用域与打开应用选择", "已授权",
                this::showAppListAuthorization);
        // 无障碍自愈：用户自行开启的开关，默认关闭
        LinearLayout selfRow = ui.row();
        ui.pad(selfRow, 12, 9);
        ui.click(selfRow, () -> selfHealSwitch.setChecked(!selfHealSwitch.isChecked()), Ui.PALE, 12);
        LinearLayout selfText = ui.col();
        selfText.addView(ui.text("无障碍自愈", 15, Ui.INK, false));
        selfHealStatus = ui.text("已关闭 · 需 ADB 授权", 12, Ui.MUTED, false);
        selfText.addView(selfHealStatus);
        ui.flex(selfRow, selfText);
        selfHealSwitch = new Switch(this);
        selfHealSwitch.setOnCheckedChangeListener((button, checked) -> onSelfHealToggled(checked));
        selfRow.addView(selfHealSwitch);
        content.addView(selfRow);
        ui.gap(content, 6);
        Button adbButton = ui.button("查看 ADB 授权方法", false, this::showSelfHealInfo);
        content.addView(adbButton);

        ui.gap(content, 8);
        content.addView(ui.text("权限与保活在这里统一管理；手势与动作页只负责手势方案与动作映射。",
                13, Ui.MUTED, false));
        updateStatuses();
    }

    @Override protected void onResume() {
        super.onResume();
        RecentsPreference.apply(this);
        updateStatuses();
    }

    private TextView row(LinearLayout parent, String title, String sub, String value, Runnable click) {
        LinearLayout row = ui.row();
        ui.pad(row, 12, 9);
        if (click != null) ui.click(row, click, Ui.PALE, 12);
        else row.setBackground(ui.shape(Ui.PALE, 12));
        LinearLayout left = ui.col();
        left.addView(ui.text(title, 15, Ui.INK, false));
        left.addView(ui.text(sub, 12, Ui.MUTED, false));
        ui.flex(row, left);
        TextView val = ui.text(value, 14, Ui.MUTED, false);
        row.addView(val);
        if (click != null) {
            ui.gap(row, 4);
            row.addView(ui.text("›", 17, Ui.MUTED, false));
        }
        parent.addView(row);
        ui.gap(parent, 6);
        return val;
    }

    private void updateStatuses() {
        updating = true;
        if (hideRecents != null) hideRecents.setChecked(RecentsPreference.isHidden(this));
        if (selfHealSwitch != null) selfHealSwitch.setChecked(AccessibilitySelfHeal.isUserEnabled(this));
        updating = false;
        if (keepAliveValue != null) {
            boolean running = GestureKeepAliveService.wanted(this)
                    && GestureKeepAliveService.heartbeatFresh(this);
            keepAliveValue.setText(running ? "运行中" : "未开启");
        }
        if (notificationValue != null) {
            notificationValue.setText(MediaState.get(this).hasNotificationAccess() ? "已开启" : "未开启");
        }
        if (accessibilityValue != null) {
            accessibilityValue.setText(AccessibilitySelfHeal.isAccessibilityEnabled(this) ? "已开启" : "未开启");
        }
        if (appListValue != null) {
            appListValue.setText(isAppListGranted() ? "已授权" : "需授权");
        }
        if (selfHealStatus != null) {
            boolean on = AccessibilitySelfHeal.isUserEnabled(this);
            boolean granted = AccessibilitySelfHeal.hasWriteSecureSettings(this);
            selfHealStatus.setText((on ? "已开启" : "已关闭") + " · "
                    + (granted ? "ADB 已授权" : "未授权（需 ADB 授权）"));
        }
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
        new AlertDialog.Builder(this)
                .setTitle("需要先授予 ADB 权限")
                .setMessage("无障碍自愈需要 WRITE_SECURE_SETTINGS 权限（不需要 root）。\n\n"
                        + "请在电脑开启 USB 调试后执行一次：\n\n"
                        + "adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS\n\n"
                        + "授权完成后点击「已授权，重试」开启开关。")
                .setPositiveButton("已授权，重试", (dialog, which) -> {
                    if (AccessibilitySelfHeal.hasWriteSecureSettings(this)) {
                        AccessibilitySelfHeal.setUserEnabled(this, true);
                        updateStatuses();
                        toast("无障碍自愈已开启");
                    } else {
                        updateStatuses();
                        toast("尚未检测到授权，请执行 ADB 命令后再试");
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
        new AlertDialog.Builder(this)
                .setTitle("授权应用列表")
                .setMessage("「方案作用域」和「打开指定应用」需要读取手机已安装应用列表，才能显示应用名称并让用户搜索选择。\n\n"
                        + "本应用已声明 QUERY_ALL_PACKAGES 权限，正常情况下安装后即可读取。\n"
                        + "如果 MIUI/HyperOS 在隐私权限中关闭了「获取应用列表」，请点击下方「打开应用信息」，在权限管理中允许读取已安装应用。\n\n"
                        + "当前状态：" + (granted ? "已授权" : "未授权"))
                .setPositiveButton("打开应用信息", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (RuntimeException e) {
                        try { startActivity(new Intent(Settings.ACTION_APPLICATION_SETTINGS)); }
                        catch (RuntimeException ignored) {}
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void toast(String text) {
        if (!isDestroyed()) android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show();
    }

    private void showSelfHealInfo() {
        new AlertDialog.Builder(this)
                .setTitle("无障碍自愈授权方法（非 root）")
                .setMessage("无障碍自愈是默认关闭的可选功能，需要在「其他设置」里手动打开开关。\n\n"
                        + "开启后：当后台巡检发现无障碍服务被系统关闭、且已获得 WRITE_SECURE_SETTINGS 权限时，"
                        + "会把 xLeaptic Service 写回 enabled_accessibility_services 并设置 accessibility_enabled=1，"
                        + "触发系统重新绑定。未开启开关时不会自动修改任何系统设置。\n\n"
                        + "本应用不包含任何 root 功能或脚本。权限可通过电脑 ADB 一次性授予：\n\n"
                        + "adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS\n\n"
                        + "未授权也不影响正常使用；此时开关无法生效，无障碍被关闭后请手动在系统设置中重新开启。")
                .setPositiveButton("知道了", null)
                .show();
    }
}