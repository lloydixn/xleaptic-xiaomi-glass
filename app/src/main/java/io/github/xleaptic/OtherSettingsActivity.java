package io.github.xleaptic;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** 独立「其他设置」页：隐藏后台卡片、后台保活状态、通知使用权、无障碍服务与自愈。 */
public final class OtherSettingsActivity extends Activity {
    private Ui ui;
    private Switch hideRecents;
    private TextView keepAliveValue, notificationValue, accessibilityValue, selfHealValue;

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
        // 无障碍自愈
        selfHealValue = row(content, "无障碍自愈", "ADB 可选授权，关闭后自动写回", "未授权",
                this::showSelfHealInfo);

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
        if (hideRecents != null) hideRecents.setChecked(RecentsPreference.isHidden(this));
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
        if (selfHealValue != null) {
            selfHealValue.setText(AccessibilitySelfHeal.hasWriteSecureSettings(this) ? "已授权" : "未授权");
        }
    }

    private void showSelfHealInfo() {
        new AlertDialog.Builder(this)
                .setTitle("无障碍自愈（非 root，可选）")
                .setMessage("本应用不包含任何 root 功能或脚本。\n\n"
                        + "单进程保活通过前台服务、1×1 无障碍悬浮窗、低频 JobScheduler 巡检和系统无障碍重绑保持手势服务。\n\n"
                        + "Android 不允许普通应用自行重新启用无障碍服务。若系统仍关闭无障碍，"
                        + "在已授予 WRITE_SECURE_SETTINGS 权限时，后台巡检才能自动写回设置并触发系统重新绑定。"
                        + "该权限不需要 root，只需在电脑开启 USB 调试后执行一次：\n\n"
                        + "adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS\n\n"
                        + "未授权时仍可正常使用；无障碍被关闭后会通过前台服务/系统设置提示手动重新开启。")
                .setPositiveButton("知道了", null)
                .show();
    }
}