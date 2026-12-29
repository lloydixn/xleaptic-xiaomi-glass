package io.github.xleaptic;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Sample;

/**
 * 健康首页（v0.7 四层布局，按已确认预览实现）：
 * ① 顶部状态栏：左侧日期切换（&lt; 今天 日期 &gt;），右侧戒指状态胶囊（电量 + 连接/同步状态点，
 *    同步中微动效，失败警示色可点重试）；同步失败顶部轻量警示条 + 一键重试，不弹窗。
 * ② Hero 今日状态评分：居中大环形仪表盘 0–100 + 一句可执行结论 + 睡眠/恢复/活动三胶囊入口。
 * ③ 24 小时时间卷轴：色块/图标标记睡眠、运动、步数、压力峰值事件。
 * ④ 指标卡片矩阵 2 列（睡眠 / 心率 / HRV / 压力 / 血氧 / 体温），其后情绪 / 周期 / 活动得分宽幅横卡。
 * 全部使用本地真实数据（{@link HealthSnapshot}），不造数据；同步中旧数据置灰 + 顶部角标微动效；
 * 空数据展示基线收集进度。底部滑动刷新与导出/一键测量入口保持不回退。
 */
final class HealthPage implements MainTab {
    static final int STEPS_TARGET = DerivedMetrics.STEPS_TARGET;
    static final double DISTANCE_TARGET_KM = DerivedMetrics.DISTANCE_TARGET_KM;
    static final double CALORIES_TARGET = DerivedMetrics.CALORIES_TARGET;

    private static final String[] MATRIX_IDS = {
            HealthMetrics.SLEEP, HealthMetrics.HEART_RATE,
            HealthMetrics.HRV, HealthMetrics.PRESSURE,
            HealthMetrics.SPO2, HealthMetrics.TEMPERATURE
    };

    private final MainActivity host;
    private final Ui ui;
    private final RingSession session;
    private final RingStore db;
    private final Supplier<String> ring;
    private final LinearLayout root;
    private final LinearLayout content;
    private final LinearLayout syncAlert;
    private final TextView syncAlertText;
    private final LinearLayout statusCapsule;
    private final View statusDot;
    private final TextView statusText;
    private final Button backButton, forwardButton, dateButton;

    private LocalDate date = LocalDate.now();
    private HealthSnapshot snapshot;
    private boolean visible, closed, todayMode = true;
    private long loadToken;
    private ObjectAnimator pulse;

    HealthPage(MainActivity host, Ui ui, RingSession session, RingStore db, Supplier<String> ring) {
        this.host = host;
        this.ui = ui;
        this.session = session;
        this.db = db;
        this.ring = ring;

        root = ui.col();
        ui.pad(root, 16, 6);

        // ---- ① 顶部状态栏：日期切换 + 戒指状态胶囊 ----
        LinearLayout topBar = ui.row();
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout dateNav = ui.row();
        dateNav.setBackground(ui.shape(Ui.CARD, 20));
        ui.pad(dateNav, 3, 3);
        backButton = ui.pill("‹", Ui.CARD2, Ui.TEXT, () -> changeDate(date.minusDays(1)));
        backButton.setTextSize(18);
        backButton.setPadding(0, 0, 0, 0);
        backButton.setMinWidth(ui.dp(32));
        backButton.setMinHeight(ui.dp(32));
        backButton.setContentDescription("前一天");
        dateNav.addView(backButton, ui.dp(32), ui.dp(32));
        ui.gap(dateNav, 2);
        dateButton = ui.pill("", Ui.CARD, Ui.TEXT, this::pickDate);
        dateButton.setTextSize(13);
        dateButton.setSingleLine(true);
        dateButton.setPadding(0, 0, 0, 0);
        ui.flex(dateNav, dateButton);
        ui.gap(dateNav, 2);
        forwardButton = ui.pill("›", Ui.CARD2, Ui.TEXT, () -> changeDate(date.plusDays(1)));
        forwardButton.setTextSize(18);
        forwardButton.setPadding(0, 0, 0, 0);
        forwardButton.setMinWidth(ui.dp(32));
        forwardButton.setMinHeight(ui.dp(32));
        forwardButton.setContentDescription("后一天");
        dateNav.addView(forwardButton, ui.dp(32), ui.dp(32));
        ui.weight(topBar, dateNav, 1f);
        ui.gap(topBar, 8);

        statusCapsule = ui.row();
        ui.pad(statusCapsule, 10, 8);
        statusCapsule.setBackground(ui.shape(Ui.CARD, 20));
        statusDot = new View(host);
        statusCapsule.addView(statusDot, ui.dp(8), ui.dp(8));
        ui.gap(statusCapsule, 6);
        statusText = ui.text("未连接", 12, Ui.TEXT2, true);
        statusText.setSingleLine(true);
        statusCapsule.addView(statusText);
        ui.click(statusCapsule, this::onStatusClick, Ui.CARD, 20);
        topBar.addView(statusCapsule);
        root.addView(topBar);
        ui.gap(root, 8);

        // ---- 同步失败轻量警示条（原因 + 一键重试，不弹窗） ----
        syncAlert = ui.row();
        ui.pad(syncAlert, 12, 8);
        ui.click(syncAlert, this::retrySync, HealthTokens.tint(Ui.DANGER, Ui.DARK ? 0.22f : 0.12f), 14);
        syncAlert.addView(new GlyphView(host, "info", Ui.DANGER, 15));
        ui.gap(syncAlert, 8);
        syncAlertText = ui.text("", 12, Ui.TEXT, false);
        ui.flex(syncAlert, syncAlertText);
        ui.gap(syncAlert, 8);
        TextView retry = ui.text("重试", 12, Ui.DANGER, true);
        ui.pad(retry, 8, 4);
        retry.setBackground(ui.shape(HealthTokens.tint(Ui.DANGER, 0.16f), 12));
        syncAlert.addView(retry);
        syncAlert.setVisibility(View.GONE);
        root.addView(syncAlert);
        ui.gap(root, 8);

        // ---- 动态内容（四层，每次数据/同步状态更新重建） ----
        content = ui.col();
        root.addView(content);

        // ---- 尾部：一键测量入口（T17 UI 段：状态呈现占位）与导出入口 ----
        ui.gap(root, 12);
        root.addView(ui.text("数据来自戒指同步的本地记录；情绪、里程、热量、活动得分、运动为本地估算（标注「AI 估算 / 估算」），"
                + "仅用于观察个人趋势，非医疗器械，不作为医疗诊断依据。", 11, Ui.TEXT3, false));
        ui.gap(root, 12);

        LinearLayout oneTap = ui.row();
        ui.pad(oneTap, 14, 12);
        Button oneTapBtn = ui.button("一键测量", false, this::openOneClickMeasure);
        oneTapBtn.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
        oneTap.addView(oneTapBtn, new LinearLayout.LayoutParams(0, ui.dp(48), 1));
        root.addView(oneTap);
        ui.gap(root, 8);

        LinearLayout export = ui.row();
        ui.pad(export, 14, 12);
        ui.click(export, host::openMyDataExport, Ui.CARD, ui.APPLE ? 16 : 20);
        export.addView(new GlyphView(host, "export", Ui.TEXT2, 18));
        ui.gap(export, 10);
        LinearLayout exportText = ui.col();
        exportText.addView(ui.text("导出当天记录", 15, Ui.TEXT, true));
        exportText.addView(ui.text("前往「我的 · 数据与导出」写入 Health Connect 或上传汇总", 11, Ui.TEXT2, false));
        ui.flex(export, exportText);
        export.addView(new GlyphView(host, "chevron_right", Ui.TEXT3, 16));
        root.addView(export);
        ui.gap(root, 12);

        root.addView(ui.text("数据仅供健康参考，非医疗器械，不作为医疗诊断依据。", 11, Ui.TEXT3, false));
        ui.gap(root, 18);

        updateDateBar();
        refreshSync();
        renderContent();
    }

    @Override public View view() { return root; }

    @Override public void onShown() {
        visible = true;
        updateDateBar();
        refreshSync();
        loadDay();
        String r = ring.get();
        if (r != null && !r.isEmpty()) session.syncEngine().autoSyncOnResume(r);
    }

    @Override public void onHidden() { visible = false; }

    void onForeground() {
        if (closed) return;
        if (todayMode && !date.equals(LocalDate.now())) {
            date = LocalDate.now();
            snapshot = null;
        }
        updateDateBar();
        if (visible) {
            refreshSync();
            loadDay();
        }
    }

    void close() {
        closed = true;
        visible = false;
        loadToken++;
        stopPulse();
    }

    void onRingChanged() {
        snapshot = null;
        if (visible) {
            refreshSync();
            loadDay();
        }
    }

    void onSyncSaved() {
        if (visible) loadDay();
        else refreshSync();
    }

    // ---- 顶部状态胶囊与同步三态 ----

    void refreshSync() {
        if (statusText == null) return;
        SyncEngine engine = session.syncEngine();
        String r = ring.get();
        boolean bound = r != null && !r.isEmpty();
        RingClient.State st = session.state();
        SyncEngine.State es = engine.state();
        int battery = session.battery();

        int dotColor = Ui.TEXT3;
        String shortStatus;
        boolean alert = false;
        String reason = "";
        if (!bound) {
            shortStatus = "未连接";
        } else if (es == SyncEngine.State.SYNCING) {
            dotColor = Ui.PRIMARY;
            shortStatus = "同步中";
        } else if (es == SyncEngine.State.FAILED) {
            dotColor = Ui.DANGER;
            shortStatus = "失败";
            alert = true;
            reason = engine.reason() == null || engine.reason().isEmpty() ? "同步未完成，请检查连接后重试" : engine.reason();
        } else if (st == RingClient.State.CONNECTING) {
            dotColor = Ui.WARNING;
            shortStatus = "连接中";
        } else if (st == RingClient.State.SCANNING) {
            dotColor = Ui.WARNING;
            shortStatus = "扫描中";
        } else if (st == RingClient.State.READY) {
            dotColor = Ui.SUCCESS;
            shortStatus = es == SyncEngine.State.DONE ? "已同步" : "已连接";
        } else {
            dotColor = Ui.TEXT3;
            shortStatus = "未连接";
        }

        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(dotColor);
        statusDot.setBackground(oval);
        statusDot.setAlpha(1f);
        String batteryText = (bound && battery >= 0) ? battery + "%" : "";
        statusText.setText(batteryText.isEmpty() ? shortStatus : batteryText + " " + shortStatus);
        statusText.setTextColor(alert ? Ui.DANGER
                : es == SyncEngine.State.SYNCING ? Ui.PRIMARY
                : st == RingClient.State.READY ? Ui.TEXT : Ui.TEXT2);
        statusCapsule.setBackground(alert ? ui.shape(HealthTokens.tint(Ui.DANGER, Ui.DARK ? 0.24f : 0.13f), 20)
                : ui.shape(Ui.CARD, 20));
        statusCapsule.setContentDescription(bound
                ? "戒指状态：" + shortStatus + (battery >= 0 ? "，电量 " + battery + "%" : "") + "，点按同步"
                : "尚未连接戒指，点按前往连接");

        boolean syncing = es == SyncEngine.State.SYNCING;
        if (syncing) startPulse(); else stopPulse();

        if (alert) {
            syncAlertText.setText("同步失败 · " + reason);
            syncAlert.setVisibility(View.VISIBLE);
        } else {
            syncAlert.setVisibility(View.GONE);
        }
        // 同步中保留旧数据，整体置灰
        content.setAlpha(syncing ? 0.55f : 1f);
    }

    private void startPulse() {
        if (pulse != null && pulse.isRunning()) return;
        pulse = ObjectAnimator.ofFloat(statusDot, "alpha", 1f, 0.22f);
        pulse.setDuration(650);
        pulse.setRepeatMode(ValueAnimator.REVERSE);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.start();
    }

    private void stopPulse() {
        if (pulse != null) {
            pulse.cancel();
            pulse = null;
        }
        if (statusDot != null) statusDot.setAlpha(1f);
    }

    private void onStatusClick() {
        String r = ring.get();
        if (r == null || r.isEmpty()) {
            host.openMyTab();
            return;
        }
        SyncEngine engine = session.syncEngine();
        if (engine.syncing()) return;
        RingClient.State state = session.state();
        if (state == RingClient.State.READY) {
            engine.manualSync(r);
        } else if (state == RingClient.State.CONNECTING || state == RingClient.State.SCANNING) {
            host.toast("正在连接戒指，请稍候");
        } else {
            host.toast("请先在「我的」连接戒指");
            host.openMyTab();
        }
    }

    private void retrySync() {
        String r = ring.get();
        if (r == null || r.isEmpty()) { host.openMyTab(); return; }
        if (session.state() == RingClient.State.READY) {
            if (!session.syncEngine().syncing()) session.syncEngine().manualSync(r);
        } else {
            host.toast("请先在「我的」连接戒指后重试");
        }
    }

    // ---- 日期切换 ----

    private void updateDateBar() {
        String label = date.equals(LocalDate.now())
                ? "今天 " + date.format(DateTimeFormatter.ofPattern("M月d日", Locale.CHINA))
                : date.format(DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA));
        dateButton.setText(label);
        dateButton.setContentDescription("选择日期，" + label);
        ui.enable(forwardButton, date.isBefore(LocalDate.now()));
    }

    private void changeDate(LocalDate next) {
        if (next.isAfter(LocalDate.now())) return;
        date = next;
        todayMode = date.equals(LocalDate.now());
        snapshot = null;
        updateDateBar();
        renderContent();
        loadDay();
    }

    private void pickDate() {
        DatePickerDialog picker = new DatePickerDialog(host, Ui.DARK ? R.style.AppDialogDark : R.style.AppDialogLight,
                (v, y, m, d) -> changeDate(LocalDate.of(y, m + 1, d)),
                date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        picker.getDatePicker().setMaxDate(System.currentTimeMillis());
        picker.show();
    }

    private void loadDay() {
        String r = ring.get();
        final String ringKey = r == null ? "" : r;
        final LocalDate requested = date;
        final double height = UserProfile.heightCm(host), weight = UserProfile.weightKg(host);
        final long token = ++loadToken;
        SyncRuntime.get(host).storage.execute(() -> {
            try {
                HealthSnapshot loaded = HealthSnapshot.load(db, ringKey, requested, height, weight);
                host.runOnUiThread(() -> {
                    if (closed || token != loadToken) return;
                    snapshot = loaded;
                    if (visible) {
                        renderContent();
                        host.contentChanged();
                    }
                });
            } catch (RuntimeException e) {
                host.runOnUiThread(() -> {
                    if (!closed) host.toast("读取本地记录失败 · " + e.getMessage());
                });
            }
        });
    }

    private void openDetail(String id) {
        Intent intent = new Intent(host, MetricDetailActivity.class);
        intent.putExtra(MetricDetailActivity.EXTRA_METRIC, id);
        intent.putExtra(MetricDetailActivity.EXTRA_DATE, date.toString());
        String r = ring.get();
        intent.putExtra(MetricDetailActivity.EXTRA_RING, r == null ? "" : r);
        host.startActivity(intent);
    }

    /** T17：一键测量入口，经 ManualMeasureController 走 0x69/0x6A type12 单包多指标。 */
    private void openOneClickMeasure() {
        if (session.state() != RingClient.State.READY) {
            host.toast("请先在「我的」连接戒指");
            return;
        }
        ManualMeasurePanel.show(host, ManualMeasure.Session.oneClick(),
                new ManualMeasureController(session, host));
    }

    private void openTodayStatus(int focusMinute) {
        Intent intent = new Intent(host, TodayStatusActivity.class);
        intent.putExtra(TodayStatusActivity.EXTRA_DATE, date.toString());
        String r = ring.get();
        intent.putExtra(TodayStatusActivity.EXTRA_RING, r == null ? "" : r);
        if (focusMinute >= 0) intent.putExtra(TodayStatusActivity.EXTRA_FOCUS_MINUTE, focusMinute);
        host.startActivity(intent);
    }

    // ---- 四层内容渲染 ----

    private void renderContent() {
        if (content == null) return;
        content.removeAllViews();
        HealthSnapshot s = snapshot;
        if (s == null) {
            LinearLayout loading = ui.card();
            loading.addView(ui.text("正在读取本地记录…", 13, Ui.TEXT3, false));
            content.addView(loading);
            return;
        }
        String scheme = UiScheme.get(host);
        if (UiScheme.A.equals(scheme)) { renderSchemeA(s); return; }
        if (UiScheme.C.equals(scheme)) { renderSchemeC(s); return; }
        // ② Hero 今日状态评分
        content.addView(heroCard(s));
        ui.gap(content, 12);
        // ③ 24 小时时间卷轴
        content.addView(timelineCard(s));
        ui.gap(content, 14);
        // ④ 指标卡片矩阵 2 列 + 宽幅横卡
        content.addView(sectionTitle("健康指标", "点按卡片查看详情"));
        ui.gap(content, 8);
        for (int i = 0; i < MATRIX_IDS.length; i += 2) {
            LinearLayout row = ui.row();
            row.setGravity(Gravity.TOP);
            row.addView(metricCard(s, MATRIX_IDS[i]), new LinearLayout.LayoutParams(0, -2, 1));
            ui.gap(row, 10);
            row.addView(metricCard(s, MATRIX_IDS[i + 1]), new LinearLayout.LayoutParams(0, -2, 1));
            content.addView(row);
            ui.gap(content, 10);
        }
        ui.gap(content, 2);
        content.addView(wideEmotion(s));
        ui.gap(content, 8);
        content.addView(wideCycle());
        ui.gap(content, 8);
        content.addView(wideActivity(s));
    }

    private View sectionTitle(String title, String hint) {
        LinearLayout row = ui.row();
        row.addView(ui.text(title, 15, Ui.TEXT, true));
        ui.flex(row, new View(host));
        row.addView(ui.text(hint, 11, Ui.TEXT3, false));
        return row;
    }

    // ---- ② Hero ----

    private View heroCard(HealthSnapshot s) {
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 22 : 26));
        ui.pad(card, 16, 14);
        card.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout head = ui.row();
        head.addView(ui.text("今日状态", 13, Ui.TEXT2, true));
        ui.gap(head, 6);
        head.addView(new GlyphView(host, "info", Ui.TEXT3, 13));
        ui.flex(head, new View(host));
        head.addView(ui.text("评分构成 ›", 12, Ui.PRIMARY, true));
        ui.click(head, () -> openTodayStatus(-1), Ui.CARD, 20);
        card.addView(head);
        ui.gap(card, 6);

        ScoreRingView ringView = new ScoreRingView(host);
        ringView.setScore(s.score.hasScore ? s.score.total : -1, s.score.grade);
        ui.click(ringView, () -> openTodayStatus(-1), Ui.CARD, 22);
        ringView.setBackground(null);
        card.addView(ringView, ui.dp(172), ui.dp(172));
        ui.gap(card, 6);

        String conclusion = s.score.hasScore ? s.score.summary
                : "继续佩戴并在晨起后同步，基线收集完成后生成今日状态评分";
        TextView summary = ui.text(conclusion, 13, Ui.TEXT2, false);
        summary.setGravity(Gravity.CENTER);
        summary.setMaxLines(3);
        card.addView(summary);
        ui.gap(card, 4);
        card.addView(ui.text(s.score.evidenceText(), 10, Ui.TEXT3, false));
        ui.gap(card, 12);

        LinearLayout pills = ui.row();
        pills.setGravity(Gravity.CENTER_VERTICAL);
        Long sleepSec = s.sleepSeconds();
        String sleepVal = sleepSec == null ? "查看" : String.format(Locale.ROOT, "%.1f 小时", sleepSec / 3600.0);
        String hrvVal = s.hrvMean() == null ? "查看" : HealthMetrics.number(s.hrvMean()) + " ms";
        String actVal = s.steps == null ? "查看" : s.steps + " 步";
        pills.addView(heroPill("moon", "睡眠", sleepVal, HealthTokens.sleep(), () -> openDetail(HealthMetrics.SLEEP)), new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(pills, 8);
        pills.addView(heroPill("pulse", "恢复", hrvVal, HealthTokens.hrv(), () -> openDetail(HealthMetrics.HRV)), new LinearLayout.LayoutParams(0, -2, 1));
        ui.gap(pills, 8);
        pills.addView(heroPill("sport", "活动", actVal, HealthTokens.activity(), () -> openDetail(HealthMetrics.STEPS)), new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(pills);
        card.setContentDescription("今日状态评分 " + s.score.grade + "，" + conclusion);
        return card;
    }

    private View heroPill(String glyph, String label, String value, int color, Runnable onClick) {
        LinearLayout pill = ui.col();
        pill.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.pad(pill, 6, 8);
        pill.setBackground(ui.shape(HealthTokens.tint(color, Ui.DARK ? 0.16f : 0.10f), 14));
        pill.addView(new GlyphView(host, glyph, color, 17));
        ui.gap(pill, 3);
        pill.addView(ui.text(label, 12, Ui.TEXT, true));
        TextView v = ui.text(value, 10, Ui.TEXT2, false);
        v.setSingleLine(true);
        pill.addView(v);
        ui.click(pill, onClick, HealthTokens.tint(color, Ui.DARK ? 0.16f : 0.10f), 14);
        pill.setContentDescription(label + " " + value + "，点按查看详情");
        return pill;
    }

    // ---- ③ 24 小时时间卷轴 ----

    private View timelineCard(HealthSnapshot s) {
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 20 : 24));
        ui.pad(card, 14, 12);
        LinearLayout head = ui.row();
        head.addView(ui.text("24 小时时间卷轴", 13, Ui.TEXT2, true));
        ui.flex(head, new View(host));
        head.addView(ui.text("按住滑动查看事件", 10, Ui.TEXT3, false));
        card.addView(head);
        ui.gap(card, 5);
        HomeTimelineView timeline = new HomeTimelineView(host);
        timeline.setData(s.today);
        card.addView(timeline, -1, ui.dp(152));
        ui.gap(card, 5);
        LinearLayout legend = ui.row();
        legend.addView(legendItem(HealthTokens.sleepDeep(), "深睡"));
        legend.addView(legendItem(HealthTokens.sleepLight(), "浅睡"));
        legend.addView(legendItem(HealthTokens.sleepRem(), "REM"));
        legend.addView(legendItem(HealthTokens.activity(), "运动/步数"));
        legend.addView(legendItem(HealthTokens.pressure(), "压力峰值"));
        card.addView(legend);
        ui.gap(card, 5);
        LinearLayout snapRow = ui.row();
        snapRow.addView(new GlyphView(host, "gauge", Ui.TEXT3, 13));
        ui.gap(snapRow, 6);
        snapRow.addView(ui.text(s.hasAnyData() ? "点按查看 24 小时完整快照与关注时刻" : "当日暂无记录，同步后显示时间卷轴", 11, Ui.TEXT3, false));
        ui.flex(snapRow, new View(host));
        snapRow.addView(new GlyphView(host, "chevron_right", Ui.TEXT3, 14));
        ui.click(snapRow, () -> openTodayStatus(-1), Ui.CARD, 12);
        card.addView(snapRow);
        return card;
    }

    private View legendItem(int color, String label) {
        LinearLayout item = ui.row();
        View dot = new View(host);
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(color);
        dot.setBackground(oval);
        item.addView(dot, ui.dp(6), ui.dp(6));
        ui.gap(item, 3);
        item.addView(ui.text(label, 9, Ui.TEXT3, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(7);
        item.setLayoutParams(lp);
        return item;
    }

    // ---- ④ 指标卡片矩阵 ----

    private Double valueOf(HealthSnapshot s, String id) {
        if (HealthMetrics.SLEEP.equals(id)) {
            Long sec = s.sleepSeconds();
            return sec == null ? null : sec / 60.0;
        }
        return HealthInsight.dailyValue(s.today, id);
    }

    private Double baselineOf(HealthSnapshot s, String id) {
        Double b;
        switch (id) {
            case HealthMetrics.SLEEP: b = s.input.sleepBase; break;
            case HealthMetrics.HEART_RATE: b = HealthInsight.baseline(s.history, HealthMetrics.HEART_RATE); break;
            case HealthMetrics.HRV: b = s.input.hrvBase; break;
            case HealthMetrics.PRESSURE: b = s.input.stressBase; break;
            case HealthMetrics.SPO2: b = HealthInsight.baseline(s.history, HealthMetrics.SPO2); break;
            case HealthMetrics.TEMPERATURE: b = s.input.tempBase; break;
            default: b = null;
        }
        return b != null && b > 0 ? b : null;
    }

    private String bigValue(String id, Double v) {
        if (v == null) return "—";
        switch (id) {
            case HealthMetrics.SLEEP: return String.format(Locale.ROOT, "%.1f", v / 60.0);
            case HealthMetrics.HEART_RATE:
            case HealthMetrics.PRESSURE: return String.valueOf(Math.round(v));
            case HealthMetrics.TEMPERATURE: return String.format(Locale.ROOT, "%.1f", v);
            default: return HealthMetrics.number(v);
        }
    }

    private String bigUnit(String id) {
        switch (id) {
            case HealthMetrics.SLEEP: return "小时";
            case HealthMetrics.PRESSURE: return "分";
            default: return HealthMetrics.unit(id);
        }
    }

    private View metricCard(HealthSnapshot s, String id) {
        int color = HealthTokens.metricColor(id);
        Double value = valueOf(s, id);
        Double baseline = baselineOf(s, id);
        HealthInsight.Trend trend = HealthInsight.trend(id, value, baseline);
        List<DayLog> history = s.history == null ? Collections.emptyList() : s.history;
        int collected = (value != null ? 1 : 0) + HealthInsight.collectedDays(history, id, HealthInsight.BASELINE_DAYS);

        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 20 : 24));
        ui.pad(card, 12, 10);
        LinearLayout head = ui.row();
        head.addView(new GlyphView(host, iconOf(id), color, 16));
        ui.gap(head, 6);
        head.addView(ui.text(HealthMetrics.label(id), 12, Ui.TEXT2, true));
        ui.flex(head, new View(host));
        head.addView(ui.text(HealthMetrics.estimated(id) ? "AI 估算" : "", 9, Ui.TEXT3, false));
        card.addView(head);
        ui.gap(card, 4);

        LinearLayout valueRow = ui.row();
        valueRow.setGravity(Gravity.BOTTOM);
        TextView big = ui.text(bigValue(id, value), 24, value == null ? Ui.TEXT3 : Ui.TEXT, true);
        big.setFontFeatureSettings("tnum");
        valueRow.addView(big);
        String unit = bigUnit(id);
        if (value != null && !unit.isEmpty()) {
            valueRow.addView(ui.text(" " + unit, 11, Ui.TEXT2, false));
        }
        card.addView(valueRow);
        ui.gap(card, 3);

        View spark;
        List<Sample> todaySamples = s.today == null ? Collections.emptyList() : s.today.get(HealthMetrics.sampleMetric(id));
        if (value == null) {
            spark = HealthSparkView.lines(host, color, null, "已收集 " + Math.min(HealthInsight.BASELINE_DAYS, collected) + "/7 天");
        } else if (HealthMetrics.SLEEP.equals(id)) {
            spark = HealthSparkView.sleep(host, color, todaySamples, "");
        } else {
            spark = HealthSparkView.lines(host, color, todaySamples, "");
        }
        card.addView(spark, -1, ui.dp(34));
        ui.gap(card, 5);

        LinearLayout foot = ui.row();
        int toneColor = HealthTokens.toneColor(trend.tone);
        foot.addView(ui.text(trend.arrow + " " + trend.word, 11, toneColor, true));
        ui.flex(foot, new View(host));
        if (trend.hasData && trend.baseline != null) {
            foot.addView(ui.text(HealthInsight.deltaText(id, trend.delta), 10, Ui.TEXT3, false));
        } else {
            foot.addView(ui.text("已收集 " + Math.min(HealthInsight.BASELINE_DAYS, collected) + "/7 天", 10, Ui.TEXT3, false));
        }
        card.addView(foot);
        ui.click(card, () -> openDetail(id), Ui.CARD, Ui.APPLE ? 20 : 24);
        card.setContentDescription(HealthMetrics.label(id) + " " + bigValue(id, value) + " " + unit
                + "，" + trend.word + "，点按查看详情");
        return card;
    }

    // ---- 宽幅横卡：情绪 / 周期 / 活动得分 ----

    private View wideEmotion(HealthSnapshot s) {
        EmotionEngine.EmotionDay e = s.emotion;
        String value = e.hasData ? e.label + " " + String.format(Locale.ROOT, "%.1f", e.score) : "暂无数据";
        String sub = e.hasData ? e.polarity + " · AI 估算（0–5 分）" : "同步健康数据后生成 AI 情绪估算";
        return wideCard("mood", HealthMetrics.EMOTION, value, sub, HealthTokens.metricColor(HealthMetrics.EMOTION),
                () -> openDetail(HealthMetrics.EMOTION), null);
    }

    private View wideCycle() {
        CycleTracker.Status st = CycleTracker.status(host, date);
        String value = st == null ? "未录入" : "周期第 " + st.cycleDay + " 天";
        String sub = st == null ? "点击手动录入上次经期开始日与周期长度" : st.phase() + " · 距下次 " + st.daysToNext + " 天";
        return wideCard("cycle", HealthMetrics.CYCLE, value, sub, HealthTokens.metricColor(HealthMetrics.CYCLE),
                () -> openDetail(HealthMetrics.CYCLE), null);
    }

    private View wideActivity(HealthSnapshot s) {
        String value = s.steps == null ? "暂无数据" : s.activityScore + " / 100";
        String sub = s.steps == null ? "同步步数后生成活动得分"
                : "步数 " + s.steps + " · " + String.format(Locale.ROOT, "%.2f km", s.distanceKm == null ? 0 : s.distanceKm)
                + " · " + Math.round(s.calories == null ? 0 : s.calories) + " kcal";
        return wideCard("sport", HealthMetrics.ACTIVITY_SCORE, value, sub, HealthTokens.metricColor(HealthMetrics.ACTIVITY_SCORE),
                () -> openDetail(HealthMetrics.ACTIVITY_SCORE),
                s.steps == null ? null : new WideAction("步数 ›", () -> openDetail(HealthMetrics.STEPS)));
    }

    private static final class WideAction {
        final String label;
        final Runnable action;

        WideAction(String label, Runnable action) { this.label = label; this.action = action; }
    }

    private View wideCard(String glyph, String metricId, String value, String sub, int color,
                          Runnable onClick, WideAction action) {
        LinearLayout card = ui.row();
        ui.pad(card, 14, 12);
        LinearLayout icon = ui.row();
        ui.pad(icon, 10, 10);
        icon.setBackground(ui.shape(HealthTokens.tint(color, Ui.DARK ? 0.20f : 0.12f), 12));
        icon.addView(new GlyphView(host, glyph, color, 19));
        card.addView(icon);
        ui.gap(card, 12);
        LinearLayout texts = ui.col();
        texts.addView(ui.text(HealthMetrics.label(metricId), 12, Ui.TEXT2, true));
        ui.gap(texts, 2);
        TextView wv = ui.text(value, 18, value.equals("暂无数据") || value.equals("未录入") ? Ui.TEXT3 : Ui.TEXT, true);
        wv.setFontFeatureSettings("tnum");
        texts.addView(wv);
        ui.gap(texts, 2);
        texts.addView(ui.text(sub, 11, Ui.TEXT3, false));
        ui.flex(card, texts);
        if (action != null) {
            TextView chip = ui.text(action.label, 11, color, true);
            ui.pad(chip, 8, 5);
            chip.setBackground(ui.shape(HealthTokens.tint(color, Ui.DARK ? 0.20f : 0.12f), 12));
            ui.click(chip, action.action, HealthTokens.tint(color, Ui.DARK ? 0.20f : 0.12f), 12);
            card.addView(chip);
            ui.gap(card, 6);
        }
        card.addView(new GlyphView(host, "chevron_right", Ui.TEXT3, 16));
        ui.click(card, onClick, Ui.CARD, Ui.APPLE ? 18 : 22);
        card.setContentDescription(HealthMetrics.label(metricId) + " " + value + "，" + sub + "，点按查看详情");
        return card;
    }

    private static String iconOf(String id) {
        switch (id) {
            case HealthMetrics.HEART_RATE: return "heart";
            case HealthMetrics.HRV: return "pulse";
            case HealthMetrics.SPO2: return "drop";
            case HealthMetrics.PRESSURE: return "gauge";
            case HealthMetrics.TEMPERATURE: return "temp";
            case HealthMetrics.SLEEP: return "moon";
            case HealthMetrics.EMOTION: return "mood";
            case HealthMetrics.CYCLE: return "cycle";
            case HealthMetrics.SPORT: return "sport";
            case HealthMetrics.STEPS: return "steps";
            case HealthMetrics.DISTANCE: return "distance";
            case HealthMetrics.CALORIES: return "calories";
            default: return "heart";
        }
    }

    // ---- 静态聚合工具（TimelineRibbonView / PressureBlockChart 等复用） ----

    static float[] hourlyAverage(List<Sample> samples) {
        float[] sum = new float[24], cnt = new float[24];
        if (samples != null) {
            for (Sample s : samples) {
                int hour = Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()).getHour();
                sum[hour] += (float) s.value; cnt[hour]++;
            }
        }
        float[] out = new float[24];
        for (int i = 0; i < 24; i++) out[i] = cnt[i] == 0 ? Float.NaN : sum[i] / cnt[i];
        return out;
    }

    static float[] hourlySteps(List<Sample> samples) {
        float[] out = new float[24];
        if (samples != null) {
            for (Sample s : samples) {
                int hour = Instant.ofEpochMilli(s.startMillis).atZone(ZoneId.systemDefault()).getHour();
                out[hour] += Math.max(0, (float) s.value);
            }
        }
        return out;
    }

    // ---- Lux 方案 A / C 第一版，按 ui-previews/leaptic-ui-yu-lan.html ----

    private String conclusionOf(HealthSnapshot s) {
        return s.score.hasScore ? s.score.summary
                : "继续佩戴并在晨起后同步，基线收集完成后生成今日状态评分";
    }

    private void renderSchemeA(HealthSnapshot s) {
        content.addView(ui.text("今日状态 · " + date.getMonthValue() + "月" + date.getDayOfMonth() + "日", 12, Ui.TEXT2, true));
        ui.gap(content, 6);
        TextView conclusion = ui.text(conclusionOf(s), 22, Ui.TEXT, true);
        content.addView(conclusion);
        ui.gap(content, 12);

        LinearLayout scoreRow = ui.row();
        scoreRow.setGravity(Gravity.TOP);
        LinearLayout scoreCard = ui.col();
        scoreCard.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 22 : 26));
        ui.pad(scoreCard, 10, 12);
        scoreCard.setGravity(Gravity.CENTER_HORIZONTAL);
        ScoreRingView ringView = new ScoreRingView(host);
        ringView.setScore(s.score.hasScore ? s.score.total : -1, s.score.grade);
        scoreCard.addView(ringView, ui.dp(118), ui.dp(118));
        ui.gap(scoreCard, 4);
        scoreCard.addView(ui.text(s.score.hasScore ? s.score.grade + " · 点看评分构成" : "点看评分构成", 11, Ui.TEXT3, false));
        ui.click(scoreCard, () -> openTodayStatus(-1), Ui.CARD, ui.APPLE ? 22 : 26);
        scoreRow.addView(scoreCard, new LinearLayout.LayoutParams(0, -2, 1.15f));
        ui.gap(scoreRow, 8);

        LinearLayout side = ui.col();
        side.addView(miniSide(s, HealthMetrics.SLEEP, "睡眠"));
        ui.gap(side, 8);
        side.addView(emotionSide(s));
        scoreRow.addView(side, new LinearLayout.LayoutParams(0, -2, 1f));
        content.addView(scoreRow);
        ui.gap(content, 14);

        String more = HealthReferences.matched(host) ? "与" + HealthReferences.profileLabel(host) + "健康基线对比" : "参考区间待填写年龄和性别";
        content.addView(sectionTitle("夜间体征", more));
        ui.gap(content, 8);
        LinearLayout nights = ui.col();
        nights.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(nights, 14, 6);
        String[] nightIds = {HealthMetrics.HRV, HealthMetrics.HEART_RATE, HealthMetrics.SPO2, HealthMetrics.TEMPERATURE, HealthMetrics.PRESSURE};
        String[] nightLabels = {"HRV", "静息心率", "血氧", "体温", "压力"};
        for (int i = 0; i < nightIds.length; i++) {
            nights.addView(nightRow(s, nightIds[i], nightLabels[i]));
            if (i < nightIds.length - 1) {
                View line = new View(host);
                line.setBackgroundColor(Ui.LINE);
                nights.addView(line, -1, Math.max(1, ui.dp(1)));
            }
        }
        content.addView(nights);
    }

    private void renderSchemeC(HealthSnapshot s) {
        content.addView(ui.text("健康", 28, Ui.TEXT, true));
        ui.gap(content, 2);
        content.addView(ui.text(date.getMonthValue() + "月" + date.getDayOfMonth() + "日", 13, Ui.TEXT2, false));
        ui.gap(content, 10);

        LinearLayout status = ui.row();
        status.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 22 : 26));
        ui.pad(status, 14, 12);
        status.setGravity(Gravity.CENTER_VERTICAL);
        ScoreRingView ringView = new ScoreRingView(host);
        ringView.setScore(s.score.hasScore ? s.score.total : -1, s.score.grade);
        status.addView(ringView, ui.dp(96), ui.dp(96));
        ui.gap(status, 10);
        LinearLayout texts = ui.col();
        texts.addView(ui.text(conclusionOf(s), 16, Ui.TEXT, true));
        ui.gap(texts, 4);
        Double sleep = schemeValue(s, HealthMetrics.SLEEP);
        HealthReferences.Band sleepBand = HealthReferences.band(host, HealthMetrics.SLEEP);
        String sub = "睡眠 " + schemeValueText(HealthMetrics.SLEEP, sleep) + (sleep == null ? "" : " 小时");
        if (sleepBand != null) sub += "（推荐 " + sleepBand.text + "）";
        Double hrv = s.hrvMean();
        HealthReferences.Band hrvBand = HealthReferences.band(host, HealthMetrics.HRV);
        if (hrv != null && hrvBand != null) sub += " · HRV " + HealthReferences.status(hrv, hrvBand);
        texts.addView(ui.text(sub, 12, Ui.TEXT2, false));
        texts.addView(ui.text("点看评分构成", 11, Ui.TEXT3, false));
        ui.flex(status, texts);
        status.addView(new GlyphView(host, "chevron_right", Ui.TEXT3, 16));
        ui.click(status, () -> openTodayStatus(-1), Ui.CARD, ui.APPLE ? 22 : 26);
        content.addView(status);
        ui.gap(content, 14);

        content.addView(sectionTitle("健康指标", "点卡片看详情与图表"));
        ui.gap(content, 8);
        String[] ids = {HealthMetrics.SLEEP, HealthMetrics.HEART_RATE, HealthMetrics.HRV,
                HealthMetrics.PRESSURE, HealthMetrics.SPO2, HealthMetrics.TEMPERATURE};
        for (int i = 0; i < ids.length; i += 2) {
            LinearLayout row = ui.row();
            row.setGravity(Gravity.TOP);
            row.addView(summaryCard(s, ids[i]), new LinearLayout.LayoutParams(0, -2, 1));
            ui.gap(row, 10);
            row.addView(summaryCard(s, ids[i + 1]), new LinearLayout.LayoutParams(0, -2, 1));
            content.addView(row);
            ui.gap(content, 10);
        }

        content.addView(sectionTitle("亮点与趋势", "按当前记录"));
        ui.gap(content, 8);
        LinearLayout highlights = ui.col();
        highlights.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(highlights, 14, 6);
        highlights.addView(highlightRow(s, HealthMetrics.SLEEP, "睡眠"));
        highlights.addView(highlightRow(s, HealthMetrics.HEART_RATE, "静息心率"));
        highlights.addView(highlightRow(s, HealthMetrics.TEMPERATURE, "体温"));
        content.addView(highlights);
    }

    private View miniSide(HealthSnapshot s, String id, String label) {
        Double value = schemeValue(s, id);
        HealthReferences.Band band = HealthReferences.band(host, id);
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 18 : 22));
        ui.pad(card, 10, 10);
        card.addView(ui.text(label, 12, Ui.TEXT2, true));
        ui.gap(card, 2);
        LinearLayout vr = ui.row();
        vr.setGravity(Gravity.BOTTOM);
        vr.addView(ui.text(schemeValueText(id, value), 22, value == null ? Ui.TEXT3 : Ui.TEXT, true));
        if (value != null) vr.addView(ui.text(" " + schemeUnit(id), 11, Ui.TEXT2, false));
        card.addView(vr);
        String tag;
        if (value == null) tag = "暂无数据";
        else if (band == null) tag = "无参考区间";
        else if (value > band.high) tag = "超推荐上限 " + String.format(Locale.ROOT, "%.1f", value - band.high) + " 小时";
        else tag = HealthReferences.status(value, band);
        card.addView(ui.text(tag, 11, Ui.TEXT2, false));
        ui.click(card, () -> openDetail(id), Ui.CARD, ui.APPLE ? 18 : 22);
        return card;
    }

    private View emotionSide(HealthSnapshot s) {
        EmotionEngine.EmotionDay e = s.emotion;
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 18 : 22));
        ui.pad(card, 10, 10);
        card.addView(ui.text("情绪", 12, Ui.TEXT2, true));
        ui.gap(card, 2);
        card.addView(ui.text(e != null && e.hasData ? e.label : "—", 18, Ui.TEXT, true));
        Double stress = s.stressMean();
        card.addView(ui.text(stress == null ? "压力暂无数据" : "压力 " + Math.round(stress) + " · 分级", 11, Ui.TEXT2, false));
        ui.click(card, () -> openDetail(HealthMetrics.EMOTION), Ui.CARD, ui.APPLE ? 18 : 22);
        return card;
    }

    private View highlightRow(HealthSnapshot s, String id, String label) {
        Double value = schemeValue(s, id);
        HealthReferences.Band band = HealthReferences.band(host, id);
        LinearLayout line = ui.col();
        ui.pad(line, 0, 8);
        String title = label + " " + schemeValueText(id, value) + (value == null ? "" : " " + schemeUnit(id));
        if (value != null && band != null) title += "，" + HealthReferences.status(value, band);
        line.addView(ui.text(title, 15, Ui.TEXT, true));
        String sub;
        if (HealthMetrics.PRESSURE.equals(id)) sub = "放松区 0–30（分级）";
        else if (band != null) sub = "参考 " + band.text;
        else sub = HealthReferences.profileNote(host);
        line.addView(ui.text(sub, 12, Ui.TEXT3, false));
        ui.click(line, () -> openDetail(id), Ui.CARD, 12);
        return line;
    }

    private Double schemeValue(HealthSnapshot s, String id) {
        if (HealthMetrics.HEART_RATE.equals(id)) return s.restingHr();
        if (HealthMetrics.SLEEP.equals(id)) {
            Long sec = s.sleepSeconds();
            return sec == null ? null : sec / 3600.0;
        }
        if (HealthMetrics.HRV.equals(id)) return s.hrvMean();
        if (HealthMetrics.SPO2.equals(id)) return s.spo2Mean();
        if (HealthMetrics.TEMPERATURE.equals(id)) return s.tempMean();
        if (HealthMetrics.PRESSURE.equals(id)) return s.stressMean();
        return valueOf(s, id);
    }

    private String schemeValueText(String id, Double v) {
        if (v == null) return "—";
        if (HealthMetrics.SLEEP.equals(id) || HealthMetrics.TEMPERATURE.equals(id) || HealthMetrics.HRV.equals(id) || HealthMetrics.SPO2.equals(id)) {
            return String.format(Locale.ROOT, "%.1f", v);
        }
        return String.valueOf(Math.round(v));
    }

    private String schemeUnit(String id) {
        if (HealthMetrics.SLEEP.equals(id)) return "小时";
        if (HealthMetrics.PRESSURE.equals(id)) return "/100";
        if (HealthMetrics.HEART_RATE.equals(id)) return "bpm";
        return HealthMetrics.unit(id);
    }

    private View nightRow(HealthSnapshot s, String id, String label) {
        Double value = schemeValue(s, id);
        boolean pressure = HealthMetrics.PRESSURE.equals(id);
        HealthReferences.Band band = pressure ? null : HealthReferences.band(host, id);
        LinearLayout row = ui.col();
        ui.pad(row, 0, 8);
        LinearLayout head = ui.row();
        head.addView(ui.text(label, 14, Ui.TEXT, true));
        ui.flex(head, new View(host));
        String valueText = schemeValueText(id, value) + (value == null ? "" : " " + schemeUnit(id));
        head.addView(ui.text(valueText, 14, value == null ? Ui.TEXT3 : Ui.TEXT, true));
        row.addView(head);
        ui.gap(row, 4);
        BaselineBarView bar = new BaselineBarView(host);
        boolean hasBand = band != null || pressure;
        bar.set(value, hasBand, pressure ? 0 : (band == null ? 0 : band.low), pressure ? 30 : (band == null ? 0 : band.high),
                HealthTokens.tint(Ui.SUCCESS, Ui.DARK ? 0.35f : 0.28f),
                HealthTokens.metricColor(id), Ui.CARD2);
        row.addView(bar, -1, ui.dp(22));
        ui.gap(row, 2);
        LinearLayout cap = ui.row();
        if (pressure) {
            cap.addView(ui.text("放松区 0–30（分级）", 11, Ui.TEXT3, false));
        } else if (band == null) {
            cap.addView(ui.text("无参考区间", 11, Ui.TEXT3, false));
        } else {
            cap.addView(ui.text("参考 " + band.text, 11, Ui.TEXT3, false));
            ui.flex(cap, new View(host));
            cap.addView(ui.text(HealthReferences.status(value, band), 11, Ui.TEXT2, true));
        }
        row.addView(cap);
        ui.click(row, () -> openDetail(id), Ui.CARD, 12);
        return row;
    }

    private View summaryCard(HealthSnapshot s, String id) {
        Double value = schemeValue(s, id);
        HealthReferences.Band band = HealthReferences.band(host, id);
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(card, 12, 12);
        LinearLayout head = ui.row();
        head.addView(ui.text(HealthMetrics.label(id), 12, Ui.TEXT2, true));
        ui.flex(head, new View(host));
        head.addView(new GlyphView(host, "chevron_right", Ui.TEXT3, 14));
        card.addView(head);
        ui.gap(card, 4);
        LinearLayout valueRow = ui.row();
        valueRow.setGravity(Gravity.BOTTOM);
        valueRow.addView(ui.text(schemeValueText(id, value), 26, value == null ? Ui.TEXT3 : Ui.TEXT, true));
        String unit = schemeUnit(id);
        if (value != null && !unit.isEmpty()) valueRow.addView(ui.text(" " + unit, 11, Ui.TEXT2, false));
        card.addView(valueRow);
        ui.gap(card, 4);
        View spark;
        List<Sample> todaySamples = s.today == null ? Collections.emptyList() : s.today.get(HealthMetrics.sampleMetric(id));
        int sparkColor = HealthTokens.metricColor(id);
        if (value == null) spark = HealthSparkView.lines(host, sparkColor, null, "暂无趋势");
        else if (HealthMetrics.SLEEP.equals(id)) spark = HealthSparkView.sleep(host, sparkColor, todaySamples, "");
        else spark = HealthSparkView.lines(host, sparkColor, todaySamples, "");
        card.addView(spark, -1, ui.dp(30));
        ui.gap(card, 4);
        if (HealthMetrics.PRESSURE.equals(id)) {
            card.addView(ui.text("放松区 0–30（分级）", 10, Ui.TEXT3, false));
        } else if (band != null) {
            card.addView(ui.text(HealthReferences.status(value, band) + " · 参考 " + band.text, 10, Ui.TEXT3, false));
        } else {
            card.addView(ui.text("无参考区间", 10, Ui.TEXT3, false));
        }
        ui.click(card, () -> openDetail(id), Ui.CARD, ui.APPLE ? 20 : 24);
        return card;
    }
}
