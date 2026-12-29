package io.github.xleaptic;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Map;

import io.github.xleaptic.protocol.Monitoring;
import io.github.xleaptic.protocol.Monitoring.Metric;

/**
 * T12 监测项目弹窗（已确认预览）：行高 56dp / 图标 22dp / 主标题 15sp / 状态 12sp，
 * 开启项带主题色选中标记；编辑表单使用上置 13sp 标签 + 6dp 间距 + 48dp 圆角 12dp 输入框，
 * 开关关闭为灰色、开启为主题色。全部弹窗容器 28dp 圆角。
 */
public final class MonitoringSettingsDialog {
    public interface ConnectionCheck { boolean ok(); }
    public interface Writer { void write(Monitoring item, boolean on, int interval); }

    private MonitoringSettingsDialog() {}

    public static void show(Activity activity, Map<Metric, Monitoring> settings,
                            ConnectionCheck check, Writer writer) {
        Ui ui = new Ui(activity);
        Metric[] metrics = Metric.values();
        LinearLayout list = ui.col();
        final AlertDialog[] holder = new AlertDialog[1];
        for (int i = 0; i < metrics.length; i++) {
            Metric metric = metrics[i];
            Monitoring item = settings == null ? null : settings.get(metric);
            String status = statusOf(metric, item);
            LinearLayout row = ui.row();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(new RippleDrawable(ColorStateList.valueOf(Ui.RIPPLE), null, null));
            row.setContentDescription(metric.label + "，" + status + "，点按设置");
            int color = item != null && item.enabled ? metricColor(metric) : Ui.TEXT3;
            row.addView(new GlyphView(activity, glyphOf(metric), color, UiSpec.MONITOR_ICON_DP),
                    new LinearLayout.LayoutParams(ui.dp(UiSpec.MONITOR_ICON_DP), ui.dp(UiSpec.MONITOR_ICON_DP)));
            ui.gap(row, 12);
            LinearLayout texts = ui.col();
            texts.addView(ui.text(metric.label, UiSpec.MONITOR_TITLE_SP,
                    item != null && item.enabled ? Ui.TEXT : Ui.TEXT2, true));
            texts.addView(ui.text(status, UiSpec.MONITOR_SUB_SP, Ui.TEXT2, false));
            ui.flex(row, texts);
            if (item != null && item.enabled) {
                row.addView(new GlyphView(activity, "check", Ui.PRIMARY, 20),
                        new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
            } else {
                row.addView(new View(activity), new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
            }
            row.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                if (item == null) {
                    Toast.makeText(activity, "未能读取此项设置，请重新连接后再试", Toast.LENGTH_LONG).show();
                } else {
                    edit(activity, item, check, writer);
                }
            });
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, ui.dp(UiSpec.MONITOR_ROW_HEIGHT_DP));
            rowLp.leftMargin = ui.dp(18);
            rowLp.rightMargin = ui.dp(18);
            list.addView(row, rowLp);
            if (i < metrics.length - 1) {
                View line = new View(activity);
                line.setBackgroundColor(Ui.LINE);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(1)));
                lp.leftMargin = ui.dp(UiSpec.MONITOR_ICON_DP + 12);
                list.addView(line, lp);
            }
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(list);
        AlertDialog dialog = ThemedDialog.builder(activity)
                .setTitle("选择监测项目")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .create();
        holder[0] = dialog;
        dialog.show();
    }

    private static String statusOf(Metric metric, Monitoring item) {
        if (item == null) return "读取失败";
        String status = item.enabled ? "开启" : "关闭";
        if (item.minimum == 0) status += " · 固件定频";
        else if (item.interval > 0) status += " · " + item.interval + " " + item.metric.unit;
        else status += " · 间隔未报告";
        return status;
    }

    private static int metricColor(Metric metric) {
        switch (metric) {
            case HEART_RATE: return HealthTokens.heart();
            case HRV: return HealthTokens.hrv();
            case OXYGEN: return HealthTokens.spo2();
            case PRESSURE: return HealthTokens.pressure();
            case TEMPERATURE: return HealthTokens.temp();
            default: return Ui.PRIMARY;
        }
    }

    private static String glyphOf(Metric metric) {
        switch (metric) {
            case HEART_RATE: return "heart";
            case HRV: return "pulse";
            case OXYGEN: return "drop";
            case PRESSURE: return "gauge";
            case TEMPERATURE: return "temp";
            default: return "gauge";
        }
    }

    private static void edit(Activity activity, Monitoring item, ConnectionCheck check, Writer writer) {
        Ui ui = new Ui(activity);
        LinearLayout form = ui.col();
        ui.pad(form, 28, 8);

        LinearLayout toggleRow = ui.row();
        toggleRow.setMinimumHeight(ui.dp(UiSpec.MONITOR_ROW_HEIGHT_DP));
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView toggleLabel = ui.text("开启" + item.metric.label + "监测",
                UiSpec.MONITOR_TITLE_SP, Ui.TEXT, true);
        ui.flex(toggleRow, toggleLabel);
        ThemedSwitch enabled = new ThemedSwitch(activity);
        enabled.setChecked(item.enabled, false);
        toggleRow.addView(enabled);
        toggleRow.setOnClickListener(v -> enabled.toggle());
        form.addView(toggleRow, new LinearLayout.LayoutParams(-1, ui.dp(UiSpec.MONITOR_ROW_HEIGHT_DP)));

        EditText period = null;
        if (item.minimum > 0) {
            String unit = item.metric.unit;
            String title = "采样间隔（" + unit + "）";
            period = FormUi.input(activity, ui,
                    item.interval == 0 ? "设备未报告；留空保留原设置"
                            : item.minimum + "–" + item.maximum(),
                    item.interval > 0 ? String.valueOf(item.interval) : "",
                    InputType.TYPE_CLASS_NUMBER);
            period.setContentDescription(title);
            FormUi.addField(form, ui, title, period);
            if (item.metric == Metric.PRESSURE) {
                ui.gap(form, 8);
                TextView note = ui.text("设备间隔参数（保留字段）为 " + item.minimum
                        + "，不是最小采样间隔；写入时原样带回，此固件未声明时间单位。", 12, Ui.TEXT2, false);
                form.addView(note);
            }
        } else {
            TextView note = ui.text("此项可独立开关，采样间隔由戒指固件控制。", 13, Ui.TEXT2, false);
            form.addView(note);
        }

        AlertDialog dialog = ThemedDialog.builder(activity)
                .setTitle(item.metric.label + "监测")
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用到戒指", null)
                .show();
        final EditText periodField = period;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int interval = item.interval;
            String text = periodField == null ? "" : periodField.getText().toString().trim();
            if (item.minimum > 0 && !text.isEmpty()) {
                try { interval = Integer.parseInt(text); } catch (NumberFormatException e) { interval = -1; }
                if (interval < item.minimum || interval > item.maximum()) {
                    periodField.setError("请输入 " + item.minimum + "–" + item.maximum() + " 内的整数");
                    return;
                }
            }
            if (!check.ok()) {
                Toast.makeText(activity, "连接已变化，请重新读取设置", Toast.LENGTH_LONG).show();
            } else if (enabled.isChecked() != item.enabled || interval != item.interval) {
                writer.write(item, enabled.isChecked(), interval);
            }
            dialog.dismiss();
        });
    }
}