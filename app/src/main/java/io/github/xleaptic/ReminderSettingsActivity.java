package io.github.xleaptic;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.xleaptic.protocol.MessagingAppKind;

/** 来电通知与消息提醒开关；不改动手势映射/设置。 */
public final class ReminderSettingsActivity extends Activity {
    private static final int REQUEST_PHONE = 7361;

    private Ui ui;
    private ReminderSettings settings;
    private TextView callPermStatus;
    private TextView notifAccessStatus;
    private boolean updating;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ThemeEngine.apply(this);
        ui = new Ui(this);
        settings = new ReminderSettings(this);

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
        TextView title = ui.text("来电与消息提醒", 18, Ui.TEXT, true);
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

        content.addView(ui.text(
                "向戒指推送来电与消息振动。ANCS 开关按原版从全 0 只置当前应用一位；挂断时发送停振指令。",
                13, Ui.TEXT2, false));
        ui.gap(content, 12);

        LinearLayout callCard = card();
        ThemedSwitch callSwitch = new ThemedSwitch(this);
        callSwitch.setChecked(settings.callEnabled());
        callSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updating) return;
            if (checked && !CallReminderCoordinator.get(this).hasPhonePermission()) {
                requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, REQUEST_PHONE);
            }
            CallReminderCoordinator.get(this).applyEnabled(checked);
            updateStatuses();
        });
        switchRow(callCard, "来电提醒", "默认关闭；需电话状态权限；仅戒指已连接时推送", callSwitch);
        callPermStatus = ui.text("", 12, Ui.TEXT2, false);
        ui.pad(callPermStatus, 10, 4);
        callCard.addView(callPermStatus);
        TextView grantPhone = ui.text("授予电话状态权限 ›", 14, Ui.PRIMARY, true);
        ui.pad(grantPhone, 10, 10);
        grantPhone.setOnClickListener(v ->
                requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, REQUEST_PHONE));
        callCard.addView(grantPhone);
        content.addView(callCard);
        ui.gap(content, 12);

        LinearLayout msgCard = card();
        ThemedSwitch msgSwitch = new ThemedSwitch(this);
        msgSwitch.setChecked(settings.messageEnabled());
        msgSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (updating) return;
            settings.setMessageEnabled(checked);
            updateStatuses();
        });
        switchRow(msgCard, "消息提醒", "需要通知使用权；按应用过滤后推送", msgSwitch);
        notifAccessStatus = ui.text("", 12, Ui.TEXT2, false);
        ui.pad(notifAccessStatus, 10, 4);
        msgCard.addView(notifAccessStatus);
        TextView grantNotif = ui.text("打开通知使用权 ›", 14, Ui.PRIMARY, true);
        ui.pad(grantNotif, 10, 10);
        grantNotif.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        });
        msgCard.addView(grantNotif);
        content.addView(msgCard);
        ui.gap(content, 12);

        LinearLayout apps = card();
        TextView appsTitle = ui.text("消息应用", 15, Ui.TEXT, true);
        ui.pad(appsTitle, 10, 8);
        apps.addView(appsTitle);
        for (MessagingAppKind kind : MessagingAppKind.values()) {
            if (!kind.listensToSystemNotification) continue;
            ThemedSwitch appSw = new ThemedSwitch(this);
            appSw.setChecked(settings.appEnabled(kind.hostKey));
            String hostKey = kind.hostKey;
            appSw.setOnCheckedChangeListener((button, checked) -> {
                if (updating) return;
                settings.setAppEnabled(hostKey, checked);
            });
            switchRow(apps, kind.displayName, kind.hostKey, appSw);
        }
        content.addView(apps);
        ui.gap(content, 16);
        content.addView(ui.text(
                "不改动手势识别、映射与手势设置。恢复出厂与 Health Connect 不在本页。",
                12, Ui.TEXT3, false));
        ui.gap(content, 20);
        updateStatuses();
    }

    @Override protected void onResume() {
        super.onResume();
        updateStatuses();
        if (settings.callEnabled()) CallReminderCoordinator.get(this).onSessionReady();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PHONE) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted && settings.callEnabled()) {
                CallReminderCoordinator.get(this).applyEnabled(true);
            }
            updateStatuses();
        }
    }

    private void updateStatuses() {
        boolean phone = CallReminderCoordinator.get(this).hasPhonePermission();
        if (callPermStatus != null) {
            callPermStatus.setText(phone ? "电话状态权限：已授予" : "电话状态权限：未授予");
        }
        if (notifAccessStatus != null) {
            notifAccessStatus.setText(notificationAccessEnabled()
                    ? "通知使用权：已开启" : "通知使用权：未开启");
        }
    }

    private boolean notificationAccessEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (flat == null || flat.isEmpty()) return false;
        ComponentName me = new ComponentName(this, MediaListenerService.class);
        for (String part : flat.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(part);
            if (cn != null && cn.equals(me)) return true;
        }
        return flat.contains(getPackageName());
    }

    private LinearLayout card() {
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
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
