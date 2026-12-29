package io.github.xleaptic;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * T17 UI 段：手动测量弹窗（状态呈现占位）。
 *
 * <p>容器沿用 T12 已确认圆角弹窗；列表行沿用监测项目行规格
 * （{@link UiSpec#MONITOR_ROW_HEIGHT_DP} 行高 / {@link UiSpec#MONITOR_ICON_DP} 图标 /
 * {@link UiSpec#MONITOR_TITLE_SP} 标题 / {@link UiSpec#MONITOR_SUB_SP} 状态）。
 * 只呈现状态：逐项点亮进度、可取消、失败可重试、结果值 + 单位；
 * 不发送任何协议指令，测量请求全部交给 {@link Driver}（代码段接入点）。
 */
public final class ManualMeasurePanel {
    /** 测量结果回报；由 {@link Driver#start} 的实现方在主线程或任意线程调用。 */
    public interface Result {
        void onValue(double value);
        void onError(String message);
    }

    /** type12 一键单包多指标结果：只回传已确认字段（心率 / HRV / 压力 / 体温）。 */
    public interface OneClickResult {
        void onValues(java.util.Map<String, Double> values);
        void onError(String message);
    }

    /** 代码段接入点：开始 / 停止一项测量。UI 段默认使用 {@link #PLACEHOLDER}。 */
    public interface Driver {
        void start(String metricId, Result result);
        void stop(String metricId);
        /** 一键测量（type12）：默认回退为未接入错误，UI 占位不受影响。 */
        default void startOneClick(OneClickResult result) {
            result.onError(PLACEHOLDER_MESSAGE);
        }
    }

    static final String PLACEHOLDER_MESSAGE = "测量协议尚未接入";

    /** 占位驱动：协议未接入，不产生任何测量值，直接回报未接入。 */
    public static final Driver PLACEHOLDER = new Driver() {
        @Override public void start(String metricId, Result result) {
            result.onError(PLACEHOLDER_MESSAGE);
        }

        @Override public void stop(String metricId) {}
    };

    private final Activity activity;
    private final Ui ui;
    private final ManualMeasure.Session session;
    private final Driver driver;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinearLayout container;
    private final Runnable advance = this::advance;
    private AlertDialog dialog;
    private ObjectAnimator pulse;
    private boolean dismissed;

    private ManualMeasurePanel(Activity activity, ManualMeasure.Session session, Driver driver) {
        this.activity = activity;
        this.ui = new Ui(activity);
        this.session = session;
        this.driver = driver;
        this.container = ui.col();
        ui.pad(container, 20, 4);
    }

    /** 打开测量弹窗；Activity 不可用时返回 null。 */
    public static ManualMeasurePanel show(Activity activity, ManualMeasure.Session session, Driver driver) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        if (session == null || session.total() == 0) return null;
        ManualMeasurePanel panel = new ManualMeasurePanel(activity, session,
                driver == null ? PLACEHOLDER : driver);
        panel.open();
        return panel;
    }

    public void dismiss() {
        if (dialog != null) dialog.dismiss();
    }

    private void open() {
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(container);
        refresh();
        dialog = ThemedDialog.builder(activity)
                .setTitle(title())
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .create();
        dialog.setOnDismissListener(d -> onDismissed());
        dialog.show();
    }

    private String title() {
        if (session.total() > 1) return "一键测量";
        return "立即测量 · " + HealthMetrics.label(session.items().get(0).metricId);
    }

    // ---- 状态呈现 ----

    private void refresh() {
        if (dismissed) return;
        stopPulse();
        container.removeAllViews();
        container.addView(headerRow());
        for (ManualMeasure.Item item : session.items()) container.addView(itemRow(item));
        ui.gap(container, 8);
        View actions = actionRow();
        ui.gap(container, 6);
        View log = ui.button("查看日志", false, () -> ManualMeasureLog.showDialog(activity));
        if (actions == null) {
            container.addView(log);
        } else {
            // 查看日志与取消/开始测量并排放在同一行，避免上下叠在一起。
            LinearLayout row = ui.row();
            ui.flex(row, log);
            ui.gap(row, 8);
            ui.flex(row, actions);
            container.addView(row);
        }
    }

    private View headerRow() {
        LinearLayout row = ui.row();
        ui.flex(row, ui.text(session.progressText(), UiSpec.MONITOR_SUB_SP, Ui.TEXT2, true));
        row.addView(ui.text(hintText(), UiSpec.MONITOR_SUB_SP, Ui.TEXT3, false));
        return row;
    }

    private String hintText() {
        if (session.running()) return "测量中，可取消";
        if (session.pending() != null) return "按顺序逐项测量";
        if (session.hasRetryable()) return "未完成项可单项重试";
        return "测量完成";
    }

    private View itemRow(ManualMeasure.Item item) {
        boolean lit = item.stage == ManualMeasure.Stage.MEASURING || item.stage == ManualMeasure.Stage.DONE;
        int color = item.stage == ManualMeasure.Stage.FAILED ? Ui.DANGER
                : lit ? HealthTokens.metricColor(item.metricId) : Ui.TEXT3;
        LinearLayout row = ui.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(new GlyphView(activity, glyphOf(item.metricId), color, UiSpec.MONITOR_ICON_DP),
                new LinearLayout.LayoutParams(ui.dp(UiSpec.MONITOR_ICON_DP), ui.dp(UiSpec.MONITOR_ICON_DP)));
        ui.gap(row, 12);
        LinearLayout texts = ui.col();
        texts.addView(ui.text(HealthMetrics.label(item.metricId), UiSpec.MONITOR_TITLE_SP,
                lit ? Ui.TEXT : Ui.TEXT2, true));
        texts.addView(ui.text(ManualMeasure.statusText(item), UiSpec.MONITOR_SUB_SP,
                statusColor(item), false));
        ui.flex(row, texts);
        View trailing = trailing(item);
        if (trailing != null) row.addView(trailing);
        row.setContentDescription(HealthMetrics.label(item.metricId) + "，" + ManualMeasure.statusText(item));
        return row;
    }

    private int statusColor(ManualMeasure.Item item) {
        switch (item.stage) {
            case MEASURING: return Ui.PRIMARY;
            case DONE: return Ui.TEXT;
            case FAILED: return Ui.DANGER;
            default: return Ui.TEXT2;
        }
    }

    private View trailing(ManualMeasure.Item item) {
        switch (item.stage) {
            case MEASURING: {
                View dot = new View(activity);
                GradientDrawable oval = new GradientDrawable();
                oval.setShape(GradientDrawable.OVAL);
                oval.setColor(HealthTokens.metricColor(item.metricId));
                dot.setBackground(oval);
                pulse = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.22f);
                pulse.setDuration(650);
                pulse.setRepeatMode(ValueAnimator.REVERSE);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.start();
                LinearLayout holder = ui.row();
                holder.addView(dot, ui.dp(8), ui.dp(8));
                return holder;
            }
            case DONE:
                return new GlyphView(activity, "check", Ui.PRIMARY, 20);
            case FAILED:
            case CANCELLED: {
                TextView chip = ui.text("重试", UiSpec.MONITOR_SUB_SP, Ui.PRIMARY, true);
                ui.pad(chip, 8, 5);
                int fill = HealthTokens.tint(Ui.PRIMARY, Ui.DARK ? 0.20f : 0.12f);
                ui.click(chip, () -> retry(item.metricId), fill, 12);
                chip.setContentDescription("重试" + HealthMetrics.label(item.metricId));
                return chip;
            }
            default:
                return new View(activity);
        }
    }

    private View actionRow() {
        if (session.running()) {
            return ui.button("取消测量", false, this::cancel);
        }
        if (session.pending() == null) return null;
        boolean started = session.doneCount() > 0 || session.hasRetryable();
        return ui.button(started ? "继续测量" : "开始测量", true, this::startNext);
    }

    // ---- 交互（只改状态，不发协议） ----

    private void startNext() {
        if (session.total() > 1) {
            startOneClick();
            return;
        }
        ManualMeasure.Item next = session.pending();
        if (next != null) start(next.metricId);
    }

    private void startOneClick() {
        ManualMeasure.Item first = session.pending();
        if (first == null) return;
        ManualMeasure.Item begun = session.beginNext();
        if (begun == null) return;
        refresh();
        driver.startOneClick(new OneClickResult() {
            @Override public void onValues(java.util.Map<String, Double> values) {
                main.post(() -> {
                    if (dismissed) return;
                    session.succeedAll(values);
                    refresh();
                    scheduleAdvance();
                });
            }

            @Override public void onError(String message) {
                main.post(() -> {
                    if (dismissed) return;
                    session.failAll(message);
                    refresh();
                });
            }
        });
    }

    private void start(String metricId) {
        ManualMeasure.Item item = session.begin(metricId);
        if (item == null) return;
        refresh();
        driver.start(item.metricId, new Result() {
            @Override public void onValue(double value) {
                deliver(item.metricId, true, value, null);
            }

            @Override public void onError(String message) {
                deliver(item.metricId, false, 0, message);
            }
        });
    }

    private void deliver(String metricId, boolean ok, double value, String error) {
        main.post(() -> {
            if (dismissed) return;
            if (ok) session.succeed(metricId, value);
            else session.fail(metricId, error);
            refresh();
            scheduleAdvance();
        });
    }

    /** 逐项点亮：当前项结束后再点亮下一项，失败不阻断。 */
    private void scheduleAdvance() {
        main.removeCallbacks(advance);
        if (!session.running() && session.pending() != null)
            main.postDelayed(advance, UiSpec.MOTION_MS);
    }

    private void advance() {
        if (dismissed || session.running()) return;
        startNext();
    }

    private void cancel() {
        ManualMeasure.Item current = session.current();
        main.removeCallbacks(advance);
        session.cancel();
        if (current != null) driver.stop(current.metricId);
        refresh();
    }

    private void retry(String metricId) {
        if (session.running()) return;
        if (!session.retry(metricId)) return;
        start(metricId);
    }

    private void onDismissed() {
        dismissed = true;
        main.removeCallbacks(advance);
        ManualMeasure.Item current = session.current();
        if (current != null) {
            session.cancel();
            driver.stop(current.metricId);
        }
        stopPulse();
    }

    private void stopPulse() {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
    }

    private static String glyphOf(String metricId) {
        switch (metricId == null ? "" : metricId) {
            case HealthMetrics.HEART_RATE: return "heart";
            case HealthMetrics.HRV: return "pulse";
            case HealthMetrics.SPO2: return "drop";
            case HealthMetrics.PRESSURE: return "gauge";
            case HealthMetrics.TEMPERATURE: return "temp";
            default: return "gauge";
        }
    }
}
