package io.github.xleaptic;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import io.github.xleaptic.ble.MonitoringDialog;
import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Sample;

/**
 * 指标详情（v0.7 六段骨架，按已确认预览实现）：
 * 顶部 返回 + 标题 + 日/周/月切换（附日期切换，保留原有日期浏览）；
 * 六个核心指标（睡眠 / 心率 / HRV / 压力 / 体温 / 血氧）统一六段：
 * ① 核心摘要（关键值 + 基线偏离标签）→ ② 主图表（约首屏 40%+图例，可按压拖动看数值）→
 * ③ 统计格（最低/平均/最高等）→ ④ 拆解对比区 → ⑤ 智能洞察卡（白话解读 + 建议）。
 * 空数据显示基线收集进度；同步中旧数据置灰 + 角标微动效；同步失败顶部轻量警示条 + 一键重试。
 * 其它指标（步数 / 里程 / 热量 / 活动得分 / 情绪 / 运动 / 周期）保持可用不回退。
 */
public final class MetricDetailActivity extends Activity {
    static final String EXTRA_METRIC = "metric", EXTRA_DATE = "date", EXTRA_RING = "ring";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA);
    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M月d日", Locale.CHINA);

    private Ui ui;
    private LinearLayout content;
    private TextView dateLabel;
    private Button prevButton, nextButton;
    private SegmentedControl periodControl;
    private String metricId;
    private LocalDate date;
    private String ring;
    private boolean closed;
    private long loadToken;
    private int period; // 0 日 / 1 周 / 2 月
    private Scrubbable mainChart;
    private HealthSnapshot loadedSnapshot;
    private LocalDate loadedDate;
    private List<DayLog> recentDays = Collections.emptyList();
    private ObjectAnimator syncPulse;
    private boolean firstResume = true;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ThemeEngine.apply(this);
        ui = new Ui(this);
        Intent intent = getIntent();
        metricId = intent == null ? null : intent.getStringExtra(EXTRA_METRIC);
        String rawDate = intent == null ? null : intent.getStringExtra(EXTRA_DATE);
        try {
            date = rawDate == null ? LocalDate.now() : LocalDate.parse(rawDate);
        } catch (RuntimeException e) {
            date = LocalDate.now();
        }
        ring = intent == null ? null : intent.getStringExtra(EXTRA_RING);
        if (ring == null || ring.isEmpty()) {
            ring = getSharedPreferences("device", MODE_PRIVATE).getString("address", "");
        }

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

        // ---- 顶部：返回 + 标题 + 说明 ----
        LinearLayout top = ui.row();
        ui.pad(top, 10, 8);
        TextView back = ui.text("‹", 26, Ui.PRIMARY, true);
        ui.pad(back, 10, 0);
        back.setContentDescription("返回健康");
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView title = ui.text(HealthMetrics.label(metricId), 18, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        ui.flex(top, title);
        TextView more = ui.text("···", 20, Ui.TEXT2, true);
        ui.pad(more, 10, 0);
        more.setContentDescription("指标说明");
        more.setOnClickListener(v -> infoDialog());
        top.addView(more);
        root.addView(top);

        // ---- 日 / 周 / 月切换 + 日期切换 ----
        LinearLayout controls = ui.row();
        ui.pad(controls, 16, 0);
        periodControl = new SegmentedControl(this, ui, new String[]{"日", "周", "月"}, 0, idx -> {
            period = idx;
            if (loadedSnapshot != null && date.equals(loadedDate)) show(loadedSnapshot);
            else render();
        });
        controls.addView(periodControl, new LinearLayout.LayoutParams(ui.dp(122), ui.dp(38)));
        ui.gap(controls, 8);

        LinearLayout dates = ui.row();
        dates.setBackground(ui.shape(Ui.CARD, 20));
        ui.pad(dates, 3, 3);
        prevButton = ui.pill("‹", Ui.CARD2, Ui.TEXT, () -> changeDate(date.minusDays(1)));
        prevButton.setTextSize(18);
        prevButton.setPadding(0, 0, 0, 0);
        prevButton.setMinWidth(ui.dp(32)); prevButton.setMinHeight(ui.dp(32));
        prevButton.setContentDescription("前一天");
        dates.addView(prevButton, ui.dp(32), ui.dp(32));
        ui.gap(dates, 2);
        dateLabel = ui.text("", 13, Ui.TEXT, true);
        dateLabel.setGravity(Gravity.CENTER);
        dateLabel.setOnClickListener(v -> pickDate());
        ui.flex(dates, dateLabel);
        ui.gap(dates, 2);
        nextButton = ui.pill("›", Ui.CARD2, Ui.TEXT, () -> changeDate(date.plusDays(1)));
        nextButton.setTextSize(18);
        nextButton.setPadding(0, 0, 0, 0);
        nextButton.setMinWidth(ui.dp(32)); nextButton.setMinHeight(ui.dp(32));
        nextButton.setContentDescription("后一天");
        dates.addView(nextButton, ui.dp(32), ui.dp(32));
        ui.weight(controls, dates, 1f);
        root.addView(controls);
        ui.gap(root, 6);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = ui.col();
        ui.pad(content, 16, 8);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        ThemeEngine.ensure(this);
        if (firstResume) { firstResume = false; return; }
        if (closed) return;
        if (loadedSnapshot != null && date.equals(loadedDate)) show(loadedSnapshot);
        else if (loadedSnapshot == null) render();
    }

    @Override protected void onDestroy() {
        closed = true;
        loadToken++;
        stopPulse();
        super.onDestroy();
    }

    private void changeDate(LocalDate next) {
        if (next.isAfter(LocalDate.now())) return;
        date = next;
        render();
    }

    private void pickDate() {
        DatePickerDialog picker = new DatePickerDialog(this, Ui.DARK ? R.style.AppDialogDark : R.style.AppDialogLight,
                (v, y, m, d) -> changeDate(LocalDate.of(y, m + 1, d)),
                date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        picker.getDatePicker().setMaxDate(System.currentTimeMillis());
        picker.show();
    }

    private void updateHeader() {
        String base = date.equals(LocalDate.now()) ? "今天 " + date.format(MD) : date.format(DAY);
        if (period == 0) dateLabel.setText(base);
        else if (period == 1) dateLabel.setText("近7天 · 至 " + date.format(MD));
        else dateLabel.setText("近30天 · 至 " + date.format(MD));
        ui.enable(nextButton, date.isBefore(LocalDate.now()));
    }

    private void infoDialog() {
        String name = HealthMetrics.label(metricId);
        String note = HealthMetrics.sourceNote(metricId);
        Ui.dialog(this).setTitle(name + " · 说明")
                .setMessage((note.isEmpty() ? "" : note + "\n\n")
                        + "图表支持按住左右拖动查看时间与数值；日/周/月切换会按所选周期汇聚本地数据，无数据时段不连线、不补值。\n\n"
                        + freq(metricId))
                .setPositiveButton("知道了", null).show();
    }

    private static String freq(String id) {
        if (HealthMetrics.HEART_RATE.equals(id)) return "定时监测：心率由戒指按固件采样间隔自动记录，可在页面下方「定时监测」查看当前设置。";
        if (HealthMetrics.HRV.equals(id)) return "定时监测：HRV 通常在静息/睡眠期间记录。";
        if (HealthMetrics.SPO2.equals(id)) return "定时监测：血氧由戒指按定时监测设置自动记录。";
        if (HealthMetrics.PRESSURE.equals(id)) return "定时监测：压力按戒指固件频率记录。";
        if (HealthMetrics.TEMPERATURE.equals(id)) return "定时监测：体温在夜间睡眠期间记录。";
        if (HealthMetrics.SLEEP.equals(id)) return "睡眠阶段来自戒指夜间自动记录（清醒/REM/浅睡/深睡）。";
        if (HealthMetrics.STEPS.equals(id)) return "步数来自戒指活动记录，按小时汇总展示，不再列出逐条明细。";
        if (HealthMetrics.DISTANCE.equals(id)) return "里程为估算值：步数 × 0.415 × 身高；可在「我的 · 身体参数与周期」修改身高。";
        if (HealthMetrics.CALORIES.equals(id)) return "热量为估算值：步数 × 体重(kg) × 0.0005 kcal；可在「我的 · 身体参数与周期」修改体重。";
        if (HealthMetrics.ACTIVITY_SCORE.equals(id)) return "活动得分为三环完成度加权（步数 50% / 里程 25% / 热量 25%）。";
        if (HealthMetrics.EMOTION.equals(id)) return "情绪为 AI 估算：本地 HRV / 静息心率 / 睡眠 / 压力 / 步数综合推断，0–5 分，仅作趋势参考。";
        if (HealthMetrics.SPORT.equals(id)) return "运动为 AI 估算：步数分桶步频 + 心率阈值检测，无数据时为空态。";
        if (HealthMetrics.CYCLE.equals(id)) return "周期为本地手动记录（上次经期开始日 + 周期长度），戒指不采集相关数据。";
        return "";
    }

    private void render() {
        if (closed) return;
        final long token = ++loadToken;
        updateHeader();
        content.removeAllViews();
        mainChart = null;
        stopPulse();
        loadedSnapshot = null;

        if (!HealthMetrics.connected(metricId)) {
            emptyCard("未知指标", "该指标暂不支持查看。");
            footer();
            return;
        }
        final String ringKey = ring == null ? "" : ring;
        final LocalDate dayDate = date;
        final SyncRuntime runtime = SyncRuntime.get(this);
        final double height = UserProfile.heightCm(this), weight = UserProfile.weightKg(this);
        TextView loading = ui.text("正在读取本地记录…", 13, Ui.TEXT3, false);
        ui.pad(loading, 4, 12);
        content.addView(loading);
        runtime.storage.execute(() -> {
            try {
                HealthSnapshot snap = HealthSnapshot.load(runtime.db, ringKey, dayDate, height, weight);
                List<DayLog> days = new ArrayList<>();
                days.add(snap.today != null ? snap.today : new DayLog(dayDate, Collections.emptyList()));
                for (int i = 1; i < 30; i++) {
                    days.add(runtime.db.read(ringKey, dayDate.minusDays(i)));
                }
                runOnUiThread(() -> {
                    if (closed || token != loadToken) return;
                    recentDays = days;
                    loadedSnapshot = snap;
                    loadedDate = dayDate;
                    show(snap);
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (closed || token != loadToken) return;
                    content.removeAllViews();
                    emptyCard("读取失败", "无法读取本地记录 · " + e.getMessage());
                    footer();
                });
            }
        });
    }

    private void show(HealthSnapshot s) {
        content.removeAllViews();
        mainChart = null;
        stopPulse();
        updateHeader();
        SyncEngine engine = RingSession.get(this).syncEngine();
        boolean syncing = engine.state() == SyncEngine.State.SYNCING;
        boolean banner = addSyncBanner(engine);
        boolean bindRequired = s.ring.isEmpty();

        if (HealthMetrics.EMOTION.equals(metricId)) { showEmotion(s); }
        else if (HealthMetrics.SPORT.equals(metricId)) { showSport(s); }
        else if (HealthMetrics.CYCLE.equals(metricId)) { showCycle(); }
        else if (HealthMetrics.DISTANCE.equals(metricId)) { showDistance(s); }
        else if (HealthMetrics.CALORIES.equals(metricId)) { showCalories(s); }
        else if (HealthMetrics.ACTIVITY_SCORE.equals(metricId)) { showActivityScore(s); }
        else if (bindRequired) {
            emptyCore(s, coreId(metricId));
        } else if (HealthMetrics.SLEEP.equals(metricId)) { showSleep(s); }
        else if (HealthMetrics.HEART_RATE.equals(metricId)) { showHeart(s); }
        else if (HealthMetrics.HRV.equals(metricId)) { showHrv(s); }
        else if (HealthMetrics.PRESSURE.equals(metricId)) { showPressure(s); }
        else if (HealthMetrics.TEMPERATURE.equals(metricId)) { showTemp(s); }
        else if (HealthMetrics.SPO2.equals(metricId)) { showSpo2(s); }
        else if (HealthMetrics.STEPS.equals(metricId)) { showSteps(s); }
        else { showSteps(s); }
        // 情绪页不提供「定时监测」测量开关入口（情绪为本地 AI 估算，无戒指监测开关）；
        // 定时监测读写逻辑与「我的 · 监测设置」入口保持不变。
        if (!HealthMetrics.EMOTION.equals(metricId)) monitoringRow();
        // T19 UI 补段：情绪页同样不显示「立即测量（后续版本开放）」禁用占位按钮
        // （情绪为本地 AI 估算，无已确认手动测量协议）；其余指标页的占位/立即测量按钮保持不变。
        // 睡眠子页删除「立即测量（后续版本开放）」禁用占位按钮（taylor 已确认）；步数等其他页面的占位保持不变。
        if (!HealthMetrics.EMOTION.equals(metricId) && !HealthMetrics.SLEEP.equals(metricId)) measureButton();
        addSevenDayReference(s);
        footer();
        // 同步中：保留旧数据整体置灰（顶部警示/角标保持高亮）
        if (syncing) {
            for (int i = banner ? 1 : 0; i < content.getChildCount(); i++) content.getChildAt(i).setAlpha(0.55f);
        }
    }

    private static String coreId(String id) {
        switch (id == null ? "" : id) {
            case HealthMetrics.HEART_RATE: case HealthMetrics.HRV: case HealthMetrics.PRESSURE:
            case HealthMetrics.TEMPERATURE: case HealthMetrics.SPO2: case HealthMetrics.SLEEP:
                return id;
            default: return HealthMetrics.SLEEP;
        }
    }

    // ---- 同步三态 ----

    private boolean addSyncBanner(SyncEngine engine) {
        SyncEngine.State es = engine.state();
        if (es == SyncEngine.State.FAILED) {
            LinearLayout row = ui.row();
            ui.pad(row, 12, 8);
            row.setBackground(ui.shape(HealthTokens.tint(Ui.DANGER, Ui.DARK ? 0.22f : 0.12f), 14));
            row.addView(new GlyphView(this, "info", Ui.DANGER, 15));
            ui.gap(row, 8);
            String reason = engine.reason() == null || engine.reason().isEmpty() ? "同步未完成" : engine.reason();
            TextView msg = ui.text("同步失败 · " + reason, 12, Ui.TEXT, false);
            ui.flex(row, msg);
            TextView retry = ui.text("重试", 12, Ui.DANGER, true);
            ui.pad(retry, 8, 4);
            retry.setBackground(ui.shape(HealthTokens.tint(Ui.DANGER, 0.16f), 12));
            ui.click(retry, this::retrySync, HealthTokens.tint(Ui.DANGER, 0.16f), 12);
            row.addView(retry);
            content.addView(row);
            ui.gap(content, 8);
            return true;
        } else if (es == SyncEngine.State.SYNCING) {
            LinearLayout row = ui.row();
            ui.pad(row, 12, 8);
            row.setBackground(ui.shape(HealthTokens.tint(Ui.PRIMARY, Ui.DARK ? 0.20f : 0.10f), 14));
            View dot = new View(this);
            GradientDrawable oval = new GradientDrawable();
            oval.setShape(GradientDrawable.OVAL);
            oval.setColor(Ui.PRIMARY);
            dot.setBackground(oval);
            row.addView(dot, ui.dp(8), ui.dp(8));
            syncPulse = ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.22f);
            syncPulse.setDuration(650);
            syncPulse.setRepeatMode(ValueAnimator.REVERSE);
            syncPulse.setRepeatCount(ValueAnimator.INFINITE);
            syncPulse.start();
            ui.gap(row, 8);
            row.addView(ui.text("同步中 · 显示上次同步的数据", 12, Ui.PRIMARY, true));
            content.addView(row);
            ui.gap(content, 8);
            return true;
        }
        return false;
    }

    private void stopPulse() {
        if (syncPulse != null) { syncPulse.cancel(); syncPulse = null; }
    }

    private void retrySync() {
        RingSession session = RingSession.get(this);
        SyncEngine engine = session.syncEngine();
        if (ring == null || ring.isEmpty()) {
            android.widget.Toast.makeText(this, "请先在「我的」连接戒指", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (session.state() == RingClient.State.READY) {
            if (!engine.syncing()) engine.manualSync(ring);
        } else {
            android.widget.Toast.makeText(this, "请先在「我的」连接戒指后重试", android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    // ---- 周期与基线工具 ----

    private int periodCount() { return period == 1 ? 7 : period == 2 ? 30 : 1; }

    private DayLog dayAt(int index) {
        return index >= 0 && index < recentDays.size() ? recentDays.get(index) : null;
    }

    private static final class Range {
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, sum;
        int n;
        Double avg() { return n == 0 ? null : sum / n; }
        Double min() { return n == 0 ? null : min; }
        Double max() { return n == 0 ? null : max; }
    }

    private Range rangeOfDays(String id, int count) {
        Range r = new Range();
        for (int i = 0; i < count; i++) {
            Double v = HealthInsight.dailyValue(dayAt(i), id);
            if (v == null) continue;
            r.min = Math.min(r.min, v); r.max = Math.max(r.max, v); r.sum += v; r.n++;
        }
        return r;
    }

    private List<Sample> samplesAcross(String sampleMetric, int count) {
        List<Sample> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            DayLog d = dayAt(i);
            if (d != null) out.addAll(d.get(sampleMetric));
        }
        return out;
    }

    private static Range rangeOfSamples(List<Sample> list, boolean skipZero) {
        Range r = new Range();
        for (Sample s : list) {
            if (skipZero && s.value <= 0) continue;
            r.min = Math.min(r.min, s.value); r.max = Math.max(r.max, s.value); r.sum += s.value; r.n++;
        }
        return r;
    }

    private Double summaryValue(HealthSnapshot s, String id) {
        if (period != 0) return rangeOfDays(id, periodCount()).avg();
        return HealthInsight.dailyValue(s.today, id);
    }

    private Double twoDayBaseline(HealthSnapshot s, String id) {
        Double b;
        switch (id) {
            case HealthMetrics.SLEEP: b = s.input.sleepBase; break;
            case HealthMetrics.HRV: b = s.input.hrvBase; break;
            case HealthMetrics.PRESSURE: b = s.input.stressBase; break;
            case HealthMetrics.TEMPERATURE: b = s.input.tempBase; break;
            default: b = HealthInsight.baseline(s.history, id); break;
        }
        return b != null && b > 0 ? b : null;
    }

    /** 有效基线：优先现有 2 日基线，缺失时用近 7 天（不含所选日）均值兜底；都没有返回 null。 */
    private Double effectiveBaseline(HealthSnapshot s, String id) {
        Double base = twoDayBaseline(s, id);
        if (base != null) return base;
        Range prev = new Range();
        for (int i = 1; i <= 7; i++) {
            Double v = HealthInsight.dailyValue(dayAt(i), id);
            if (v == null) continue;
            prev.min = Math.min(prev.min, v); prev.max = Math.max(prev.max, v); prev.sum += v; prev.n++;
        }
        return prev.avg();
    }

    private Double sevenDayMean(String id) {
        return rangeOfDays(id, Math.min(7, Math.max(1, recentDays.size()))).avg();
    }

    private int collectedDays(String id) {
        return HealthInsight.collectedDays(recentDays, id, HealthInsight.BASELINE_DAYS);
    }

    // ---- 通用六段组件 ----

    private LinearLayout mainCard() {
        LinearLayout c = ui.col();
        c.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 22 : 26));
        ui.pad(c, 16, 14);
        return c;
    }

    private TextView pillTag(String text, int color) {
        TextView t = ui.text(text, 11, color, true);
        ui.pad(t, 8, 4);
        t.setBackground(ui.shape(HealthTokens.tint(color, Ui.DARK ? 0.20f : 0.12f), 12));
        return t;
    }

    private void addSummaryCard(String label, String big, String unit, HealthInsight.Trend trend,
                                String baselineLine, String subtitle) {
        LinearLayout card = mainCard();
        LinearLayout head = ui.row();
        head.addView(ui.text(label, 13, Ui.TEXT2, true));
        ui.flex(head, new View(this));
        int tone = HealthTokens.toneColor(trend.tone);
        head.addView(pillTag(trend.arrow + " " + trend.word, tone));
        card.addView(head);
        ui.gap(card, 6);
        LinearLayout valueRow = ui.row();
        valueRow.setGravity(Gravity.BOTTOM);
        valueRow.addView(ui.text(big, 36, big.equals("—") ? Ui.TEXT3 : Ui.TEXT, true));
        if (!unit.isEmpty() && !big.equals("—")) valueRow.addView(ui.text(" " + unit, 13, Ui.TEXT2, false));
        tabular((TextView) valueRow.getChildAt(0));
        card.addView(valueRow);
        if (baselineLine != null && !baselineLine.isEmpty()) {
            ui.gap(card, 3);
            TextView b = ui.text(baselineLine, 12, Ui.TEXT2, false);
            card.addView(b);
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            ui.gap(card, 2);
            card.addView(ui.text(subtitle, 11, Ui.TEXT3, false));
        }
        content.addView(card);
        ui.gap(content, 10);
    }

    private void addChartCard(String title, View chart, int heightDp, LegendItem... legends) {
        LinearLayout card = mainCard();
        LinearLayout head = ui.row();
        head.addView(ui.text(title, 13, Ui.TEXT2, true));
        ui.flex(head, new View(this));
        head.addView(ui.text("按住拖动看数值", 10, Ui.TEXT3, false));
        card.addView(head);
        ui.gap(card, 4);
        card.addView(chart, -1, ui.dp(heightDp));
        if (legends != null && legends.length > 0) {
            ui.gap(card, 4);
            LinearLayout leg = ui.row();
            leg.setGravity(Gravity.CENTER_VERTICAL);
            for (LegendItem item : legends) {
                leg.addView(legendDot(item.color, item.label));
            }
            card.addView(leg);
        }
        content.addView(card);
        ui.gap(content, 10);
    }

    private static final class LegendItem {
        final int color;
        final String label;
        LegendItem(int color, String label) { this.color = color; this.label = label; }
    }

    private View legendDot(int color, String label) {
        LinearLayout item = ui.row();
        View dot = new View(this);
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(color);
        dot.setBackground(oval);
        item.addView(dot, ui.dp(7), ui.dp(7));
        ui.gap(item, 4);
        item.addView(ui.text(label, 10, Ui.TEXT2, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = ui.dp(10);
        item.setLayoutParams(lp);
        return item;
    }

    private void addStatsGrid(String[][] items) {
        LinearLayout grid = ui.col();
        for (int i = 0; i + 1 < items.length; i += 2) {
            LinearLayout row = ui.row();
            row.setGravity(Gravity.TOP);
            row.addView(statTile(items[i][0], items[i][1]), new LinearLayout.LayoutParams(0, -2, 1));
            ui.gap(row, 8);
            row.addView(statTile(items[i + 1][0], items[i + 1][1]), new LinearLayout.LayoutParams(0, -2, 1));
            grid.addView(row);
            if (i + 2 < items.length) ui.gap(grid, 8);
        }
        content.addView(grid);
        ui.gap(content, 10);
    }

    private View statTile(String label, String value) {
        LinearLayout tile = ui.col();
        tile.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 16 : 20));
        ui.pad(tile, 12, 10);
        tile.addView(ui.text(label, 11, Ui.TEXT3, false));
        ui.gap(tile, 3);
        TextView v = ui.text(value, 16, Ui.TEXT, true);
        tabular(v);
        v.setSingleLine(true);
        tile.addView(v);
        return tile;
    }

    private static void tabular(TextView v) {
        v.setFontFeatureSettings("tnum");
    }

    private void addBreakdownCard(String title, View... rows) {
        LinearLayout card = mainCard();
        card.addView(ui.text(title, 13, Ui.TEXT2, true));
        ui.gap(card, 8);
        for (View row : rows) card.addView(row);
        content.addView(card);
        ui.gap(content, 10);
    }

    private View breakdownRow(String label, String value, int color, double fraction) {
        LinearLayout wrap = ui.col();
        LinearLayout row = ui.row();
        if (color != 0) {
            View dot = new View(this);
            GradientDrawable oval = new GradientDrawable();
            oval.setShape(GradientDrawable.OVAL);
            oval.setColor(color);
            dot.setBackground(oval);
            row.addView(dot, ui.dp(7), ui.dp(7));
            ui.gap(row, 6);
        }
        row.addView(ui.text(label, 12, Ui.TEXT2, false));
        ui.flex(row, new View(this));
        TextView bv = ui.text(value, 12, Ui.TEXT, true);
        tabular(bv);
        row.addView(bv);
        wrap.addView(row);
        if (fraction >= 0) {
            ui.gap(wrap, 4);
            ShareBarView bar = new ShareBarView(this, new ShareBarView.Seg("", color == 0 ? Ui.PRIMARY : color, fraction),
                    new ShareBarView.Seg("", Ui.CARD2, Math.max(0, 1 - fraction)));
            wrap.addView(bar, -1, ui.dp(6));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = ui.dp(8);
        wrap.setLayoutParams(lp);
        return wrap;
    }

    private View plainRow(String label, String value) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 5);
        row.addView(ui.text(label, 12, Ui.TEXT2, false));
        ui.flex(row, new View(this));
        TextView pv = ui.text(value, 12, Ui.TEXT, true);
        tabular(pv);
        row.addView(pv);
        return row;
    }

    private void addInsightCard(HealthInsight.Insight insight) {
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 22 : 26));
        ui.pad(card, 16, 14);
        LinearLayout head = ui.row();
        head.addView(new GlyphView(this, "info", HealthTokens.toneColor(insight.tone), 16));
        ui.gap(head, 6);
        head.addView(ui.text("智能洞察", 13, Ui.TEXT2, true));
        ui.flex(head, new View(this));
        head.addView(pillTag("基于本地数据", Ui.TEXT2));
        card.addView(head);
        ui.gap(card, 8);
        card.addView(ui.text(insight.title, 16, Ui.TEXT, true));
        ui.gap(card, 4);
        TextView body = ui.text(insight.body, 13, Ui.TEXT2, false);
        body.setLineSpacing(ui.dp(2), 1f);
        card.addView(body);
        ui.gap(card, 8);
        LinearLayout suggestion = ui.col();
        suggestion.setBackground(ui.shape(Ui.CARD2, Ui.APPLE ? 14 : 16));
        ui.pad(suggestion, 12, 10);
        suggestion.addView(ui.text("建议", 11, HealthTokens.toneColor(insight.tone), true));
        ui.gap(suggestion, 3);
        TextView sg = ui.text(insight.suggestion, 12, Ui.TEXT, false);
        sg.setLineSpacing(ui.dp(2), 1f);
        suggestion.addView(sg);
        card.addView(suggestion);
        ui.gap(card, 6);
        card.addView(ui.text("白话解读由本地数据生成，仅作趋势参考，不构成医疗建议。", 10, Ui.TEXT3, false));
        content.addView(card);
        ui.gap(content, 12);
    }

    private void progressDots(LinearLayout parent, int collected) {
        LinearLayout dots = ui.row();
        ui.pad(dots, 0, 4);
        int n = Math.max(0, Math.min(HealthInsight.BASELINE_DAYS, collected));
        for (int i = 0; i < HealthInsight.BASELINE_DAYS; i++) {
            View dot = new View(this);
            GradientDrawable oval = new GradientDrawable();
            oval.setShape(GradientDrawable.RECTANGLE);
            oval.setCornerRadius(ui.dp(4));
            oval.setColor(i < n ? Ui.PRIMARY : Ui.LINE);
            dot.setBackground(oval);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(6), 1);
            lp.rightMargin = i < HealthInsight.BASELINE_DAYS - 1 ? ui.dp(4) : 0;
            dots.addView(dot, lp);
        }
        parent.addView(dots);
        ui.gap(parent, 4);
        parent.addView(ui.text(HealthInsight.progressText(n), 11, Ui.TEXT2, false));
    }

    // ---- ① 空数据骨架：展示基线收集进度 ----

    private void emptyCore(HealthSnapshot s, String id) {
        int collected = collectedDays(id);
        String name = HealthMetrics.label(id);
        LinearLayout card = mainCard();
        LinearLayout head = ui.row();
        head.addView(ui.text(HealthInsight.periodLabel(period) + name, 13, Ui.TEXT2, true));
        ui.flex(head, new View(this));
        head.addView(pillTag("基线收集中", Ui.TEXT2));
        card.addView(head);
        ui.gap(card, 6);
        card.addView(ui.text("—", 36, Ui.TEXT3, true));
        ui.gap(card, 4);
        card.addView(ui.text("当前周期还没有" + name + "本地记录。", 12, Ui.TEXT2, false));
        ui.gap(card, 6);
        progressDots(card, collected);
        content.addView(card);
        ui.gap(content, 10);

        LinearLayout chartCard = mainCard();
        chartCard.addView(ui.text(name + "图表", 13, Ui.TEXT2, true));
        ui.gap(chartCard, 8);
        TextView ph = ui.text("同步后在这里显示" + name + "图表；不补造数据。", 12, Ui.TEXT3, false);
        ph.setGravity(Gravity.CENTER);
        chartCard.addView(ph, -1, ui.dp(120));
        content.addView(chartCard);
        ui.gap(content, 10);

        addStatsGrid(new String[][]{
                {"最低", "—"}, {"平均", "—"}, {"最高", "—"}, {"记录数", "0"}
        });
        addBreakdownCard("基线收集进度",
                breakdownRow("已收集天数", Math.min(HealthInsight.BASELINE_DAYS, collected) + " / " + HealthInsight.BASELINE_DAYS + " 天",
                        Ui.PRIMARY, collected / (double) HealthInsight.BASELINE_DAYS),
                plainRow("说明", "连续 7 天后基线更稳定"));
        addInsightCard(HealthInsight.insight(id, null, null, null, null));
    }

    // ---- 睡眠：阶梯分期甘特图 + 四阶段占比堆叠条 + 潜伏期/觉醒 ----

    private void showSleep(HealthSnapshot s) {
        int count = periodCount();
        Range nights = rangeOfDays(HealthMetrics.SLEEP, count);
        if (nights.n == 0) { emptyCore(s, HealthMetrics.SLEEP); return; }
        List<DayLog> nightDays = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            DayLog d = dayAt(i);
            if (d != null && TodayScore.sleepMinutes(d) != null) nightDays.add(d);
        }
        double value = nights.avg();
        Double baseline = effectiveBaseline(s, HealthMetrics.SLEEP);
        HealthInsight.Trend trend = HealthInsight.trend(HealthMetrics.SLEEP, value, baseline);
        long deep = 0, light = 0, rem = 0, awake = 0;
        double effSum = 0, latSum = 0, awkSum = 0;
        long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
        for (DayLog d : nightDays) {
            HealthInsight.SleepStats st = HealthInsight.sleepStats(d.get(Sample.SLEEP));
            deep += st.deepMs; light += st.lightMs; rem += st.remMs; awake += st.awakeMs;
            if (st.efficiency >= 0) effSum += st.efficiency;
            latSum += st.latencyMin; awkSum += st.awakenings;
            first = Math.min(first, st.firstStart); last = Math.max(last, st.lastEnd);
        }
        int n = Math.max(1, nightDays.size());
        double eff = effSum / n, lat = latSum / n, awk = awkSum / n;
        String label = HealthInsight.periodLabel(period) + "睡眠时长";
        String baselineLine;
        if (baseline == null) baselineLine = HealthInsight.progressText(collectedDays(HealthMetrics.SLEEP));
        else baselineLine = "基线 " + formatHours(baseline) + " · 较基线 " + HealthInsight.deltaText(HealthMetrics.SLEEP, trend.delta);
        String sub;
        ZoneId zone = ZoneId.systemDefault();
        if (period == 0 && first < last) {
            sub = TIME.format(Instant.ofEpochMilli(first).atZone(zone)) + " → " + TIME.format(Instant.ofEpochMilli(last).atZone(zone))
                    + " · 睡眠效率 " + Math.round(eff * 100) + "%";
        } else {
            sub = "共 " + nightDays.size() + " 晚有记录 · 平均睡眠效率 " + Math.round(eff * 100) + "%";
        }
        addSummaryCard(label, formatHours(value), "", trend, baselineLine, sub);

        // 主图：阶梯分期甘特图（日：单晚；周/月：多晚）
        SleepGanttChart chart = period == 0
                ? SleepGanttChart.day(this, s.today == null ? Collections.emptyList() : s.today.get(Sample.SLEEP))
                : SleepGanttChart.period(this, recentDays, count);
        mainChart = chart;
        addChartCard("睡眠分期甘特图", chart, 218,
                new LegendItem(HealthTokens.sleepAwake(), "清醒"),
                new LegendItem(HealthTokens.sleepRem(), "REM"),
                new LegendItem(HealthTokens.sleepLight(), "浅睡"),
                new LegendItem(HealthTokens.sleepDeep(), "深睡"));

        // ③ 统计格
        addStatsGrid(new String[][]{
                {"总时长", formatHours(value)},
                {"睡眠效率", Math.round(eff * 100) + "%"},
                {"入睡潜伏期", Math.round(lat) + " 分钟"},
                {"觉醒次数", period == 0 ? String.valueOf(Math.round(awk)) : String.format(Locale.ROOT, "%.1f 次/晚", awk)}
        });

        // ④ 拆解：四阶段占比堆叠条 + 明细
        long total = deep + light + rem + awake;
        ShareBarView share = new ShareBarView(this,
                new ShareBarView.Seg("深睡", HealthTokens.sleepDeep(), deep),
                new ShareBarView.Seg("浅睡", HealthTokens.sleepLight(), light),
                new ShareBarView.Seg("REM", HealthTokens.sleepRem(), rem),
                new ShareBarView.Seg("清醒", HealthTokens.sleepAwake(), awake));
        LinearLayout shareWrap = ui.col();
        shareWrap.addView(share, -1, ui.dp(16));
        ui.gap(shareWrap, 10);
        shareWrap.addView(breakdownRow("深睡", formatHours(deep / 60000.0) + " · " + pct(deep, total),
                HealthTokens.sleepDeep(), total <= 0 ? -1 : deep / (double) total));
        shareWrap.addView(breakdownRow("浅睡", formatHours(light / 60000.0) + " · " + pct(light, total),
                HealthTokens.sleepLight(), total <= 0 ? -1 : light / (double) total));
        shareWrap.addView(breakdownRow("REM", formatHours(rem / 60000.0) + " · " + pct(rem, total),
                HealthTokens.sleepRem(), total <= 0 ? -1 : rem / (double) total));
        shareWrap.addView(breakdownRow("清醒", formatHours(awake / 60000.0) + " · " + pct(awake, total),
                HealthTokens.sleepAwake(), total <= 0 ? -1 : awake / (double) total));
        addBreakdownCard("四阶段占比与拆解", shareWrap);

        addInsightCard(HealthInsight.insight(HealthMetrics.SLEEP, value, baseline, nights.min(), nights.max()));
    }

    // ---- 心率：折线 + 采样点 + 静息线 + 极值标记 + 灰色常规心率带 ----

    private void showHeart(HealthSnapshot s) {
        int count = periodCount();
        List<Sample> samples = samplesAcross(Sample.HEART_RATE, count);
        Range range = rangeOfSamples(samples, true);
        if (range.n == 0) { emptyCore(s, HealthMetrics.HEART_RATE); return; }
        double value = summaryValue(s, HealthMetrics.HEART_RATE);
        Double baseline = effectiveBaseline(s, HealthMetrics.HEART_RATE);
        HealthInsight.Trend trend = HealthInsight.trend(HealthMetrics.HEART_RATE, value, baseline);
        Double restDouble = TodayScore.restingHeartRate(s.today);
        double rest = restDouble == null ? 0 : restDouble;
        String baselineLine = baseline == null ? HealthInsight.progressText(collectedDays(HealthMetrics.HEART_RATE))
                : "基线 " + Math.round(baseline) + " bpm · 较基线 " + HealthInsight.deltaText(HealthMetrics.HEART_RATE, trend.delta);
        String sub = (rest > 0 ? "静息心率 " + Math.round(rest) + " bpm · " : "")
                + (period == 0 ? "今日样本 " + range.n + " 条" : "近周期样本 " + range.n + " 条");
        addSummaryCard(HealthInsight.periodLabel(period) + "平均心率", String.valueOf(Math.round(value)), "bpm",
                trend, baselineLine, sub);

        HeartZoneChart chart = period == 0
                ? HeartZoneChart.day(this, s.today == null ? Collections.emptyList() : s.today.get(Sample.HEART_RATE), rest)
                : HeartZoneChart.period(this, recentDays, count, rest);
        mainChart = chart;
        addChartCard("心率折线", chart, 220,
                new LegendItem(HealthTokens.heart(), "心率"),
                new LegendItem(Ui.WARNING, "静息线"),
                new LegendItem(Ui.DANGER, "极值"),
                new LegendItem(MonetPalette.alpha(Ui.TEXT3, 0.35f), "常规 60–100"));

        addStatsGrid(new String[][]{
                {"最低", Math.round(range.min) + " bpm"},
                {"平均", Math.round(value) + " bpm"},
                {"最高", Math.round(range.max) + " bpm"},
                {"静息心率", rest > 0 ? Math.round(rest) + " bpm" : "—"}
        });

        int[] zones = new int[4];
        for (Sample sm : samples) {
            double v = sm.value;
            if (v <= 0) continue;
            if (v < 60) zones[0]++;
            else if (v < 100) zones[1]++;
            else if (v < 120) zones[2]++;
            else zones[3]++;
        }
        String[] zLabels = {"静息 <60", "常规 60–100", "偏高 100–120", "高 ≥120"};
        int[] zColors = {HealthTokens.spo2(), HealthTokens.heart(), Ui.WARNING, Ui.DANGER};
        LinearLayout shareWrap = ui.col();
        ShareBarView share = new ShareBarView(this,
                new ShareBarView.Seg(zLabels[0], zColors[0], zones[0]),
                new ShareBarView.Seg(zLabels[1], zColors[1], zones[1]),
                new ShareBarView.Seg(zLabels[2], zColors[2], zones[2]),
                new ShareBarView.Seg(zLabels[3], zColors[3], zones[3]));
        shareWrap.addView(share, -1, ui.dp(16));
        ui.gap(shareWrap, 10);
        for (int i = 0; i < 4; i++) {
            shareWrap.addView(breakdownRow(zLabels[i], zones[i] + " 条 · " + pct(zones[i], range.n),
                    zColors[i], range.n <= 0 ? -1 : zones[i] / (double) range.n));
        }
        addBreakdownCard("心率区间占比", shareWrap);
        addInsightCard(HealthInsight.insight(HealthMetrics.HEART_RATE, value, baseline, range.min(), range.max()));
    }

    // ---- HRV：夜间折线 + 7 日均值 + 基线偏离色带 ----

    private void showHrv(HealthSnapshot s) {
        int count = periodCount();
        List<Sample> samples = samplesAcross(Sample.HRV, count);
        Range range = rangeOfSamples(samples, true);
        if (range.n == 0) { emptyCore(s, HealthMetrics.HRV); return; }
        double value = summaryValue(s, HealthMetrics.HRV);
        Double seven = sevenDayMean(HealthMetrics.HRV);
        Double base = effectiveBaseline(s, HealthMetrics.HRV);
        if (base == null) base = seven;
        HealthInsight.Trend trend = HealthInsight.trend(HealthMetrics.HRV, value, base);
        String baselineLine = base == null ? HealthInsight.progressText(collectedDays(HealthMetrics.HRV))
                : "基线 " + HealthMetrics.number(base) + " ms · 较基线 " + HealthInsight.deltaText(HealthMetrics.HRV, trend.delta)
                + (seven != null ? " · 7日均值 " + HealthMetrics.number(seven) + " ms" : "");
        addSummaryCard(HealthInsight.periodLabel(period) + "平均 HRV", HealthMetrics.number(value), "ms",
                trend, baselineLine, "样本 " + range.n + " 条 · 夜间静息记录");

        HrvTrendChart chart = period == 0
                ? HrvTrendChart.day(this, s.today == null ? Collections.emptyList() : s.today.get(Sample.HRV),
                        base == null ? 0 : base, seven == null ? 0 : seven)
                : HrvTrendChart.period(this, recentDays, count, base == null ? 0 : base, seven == null ? 0 : seven);
        mainChart = chart;
        addChartCard("HRV 夜间折线", chart, 220,
                new LegendItem(HealthTokens.hrv(), "HRV"),
                new LegendItem(Ui.INFO, "7日均值"),
                new LegendItem(MonetPalette.alpha(HealthTokens.hrv(), 0.35f), "基线偏离带 ±10%／±20%"),
                new LegendItem(MonetPalette.alpha(Ui.WARNING, 0.35f), "偏离区"));

        addStatsGrid(new String[][]{
                {"最低", HealthMetrics.number(range.min) + " ms"},
                {"平均", HealthMetrics.number(value) + " ms"},
                {"最高", HealthMetrics.number(range.max) + " ms"},
                {period == 0 ? "夜间样本数" : "记录天数", String.valueOf(period == 0 ? range.n : rangeOfDays(HealthMetrics.HRV, count).n)}
        });

        double inBand = 0;
        int bandTotal = 0;
        if (base != null && base > 0) {
            for (Sample sm : samples) {
                if (sm.value <= 0) continue;
                bandTotal++;
                if (sm.value >= base * 0.90 && sm.value <= base * 1.10) inBand++;
            }
        }
        LinearLayout bd = ui.col();
        bd.addView(plainRow("7 日均值", seven == null ? "—" : HealthMetrics.number(seven) + " ms"));
        bd.addView(plainRow("基线", base == null ? "—" : HealthMetrics.number(base) + " ms"));
        bd.addView(plainRow("偏离基线", base == null ? "—" : HealthInsight.deltaText(HealthMetrics.HRV, value - base)));
        bd.addView(plainRow("基线带内占比", bandTotal == 0 ? "—" : Math.round(inBand * 100 / bandTotal) + "%"));
        addBreakdownCard("基线偏离拆解", bd);
        addInsightCard(HealthInsight.insight(HealthMetrics.HRV, value, base, range.min(), range.max()));
    }

    // ---- 压力：24h 分段色块柱状图（青→蓝→橙→红）+ 状态时长占比条 ----

    private void showPressure(HealthSnapshot s) {
        int count = periodCount();
        List<Sample> samples = samplesAcross(Sample.PRESSURE, count);
        Range range = rangeOfSamples(samples, false);
        if (range.n == 0) { emptyCore(s, HealthMetrics.PRESSURE); return; }
        double value = summaryValue(s, HealthMetrics.PRESSURE);
        Double baseline = effectiveBaseline(s, HealthMetrics.PRESSURE);
        HealthInsight.Trend trend = HealthInsight.trend(HealthMetrics.PRESSURE, value, baseline);
        String baselineLine = baseline == null ? HealthInsight.progressText(collectedDays(HealthMetrics.PRESSURE))
                : "基线 " + Math.round(baseline) + " 分 · 较基线 " + HealthInsight.deltaText(HealthMetrics.PRESSURE, trend.delta);
        addSummaryCard(HealthInsight.periodLabel(period) + "平均压力", String.valueOf(Math.round(value)), "分",
                trend, baselineLine, period == 0 ? "今日 24 小时分段统计" : "近周期日级均值统计");

        PressureBlockChart chart = period == 0
                ? PressureBlockChart.day(this, s.today == null ? Collections.emptyList() : s.today.get(Sample.PRESSURE))
                : PressureBlockChart.period(this, recentDays, count);
        mainChart = chart;
        addChartCard("24 小时压力分段", chart, 220,
                new LegendItem(HealthTokens.pressureRelaxed(), "放松"),
                new LegendItem(HealthTokens.pressureNormal(), "正常"),
                new LegendItem(HealthTokens.pressureHigh(), "偏高"),
                new LegendItem(HealthTokens.pressureVeryHigh(), "高压力"));

        // 状态占比：日 = 小时均值桶，周/月 = 日级均值
        int[] tiers = new int[4];
        int tierTotal = 0;
        if (period == 0) {
            List<Sample> today = s.today == null ? Collections.emptyList() : s.today.get(Sample.PRESSURE);
            float[] hourly = HealthPage.hourlyAverage(today);
            for (float v : hourly) {
                if (Float.isNaN(v) || v <= 0) continue;
                tiers[tierIndex(v)]++; tierTotal++;
            }
        } else {
            for (int i = 0; i < count; i++) {
                Double v = HealthInsight.dailyValue(dayAt(i), HealthMetrics.PRESSURE);
                if (v == null) continue;
                tiers[tierIndex(v)]++; tierTotal++;
            }
        }
        String[] tLabels = {"放松 <30", "正常 30–54", "偏高 55–74", "高压力 ≥75"};
        int[] tColors = {HealthTokens.pressureRelaxed(), HealthTokens.pressureNormal(),
                HealthTokens.pressureHigh(), HealthTokens.pressureVeryHigh()};
        double highPct = tierTotal == 0 ? 0 : tiers[3] * 100.0 / tierTotal;
        addStatsGrid(new String[][]{
                {"最低", Math.round(range.min) + " 分"},
                {"平均", Math.round(value) + " 分"},
                {"最高", Math.round(range.max) + " 分"},
                {"高压力占比", Math.round(highPct) + "%"}
        });

        LinearLayout bd = ui.col();
        ShareBarView share = new ShareBarView(this,
                new ShareBarView.Seg(tLabels[0], tColors[0], tiers[0]),
                new ShareBarView.Seg(tLabels[1], tColors[1], tiers[1]),
                new ShareBarView.Seg(tLabels[2], tColors[2], tiers[2]),
                new ShareBarView.Seg(tLabels[3], tColors[3], tiers[3]));
        bd.addView(share, -1, ui.dp(16));
        ui.gap(bd, 10);
        for (int i = 0; i < 4; i++) {
            bd.addView(breakdownRow(tLabels[i], (period == 0 ? tiers[i] + " 小时 · " : tiers[i] + " 天 · ")
                    + pct(tiers[i], tierTotal), tColors[i], tierTotal <= 0 ? -1 : tiers[i] / (double) tierTotal));
        }
        addBreakdownCard("压力状态占比", bd);
        addInsightCard(HealthInsight.insight(HealthMetrics.PRESSURE, value, baseline, range.min(), range.max()));
    }

    private static int tierIndex(double v) {
        if (v < 30) return 0;
        if (v < 55) return 1;
        if (v < 75) return 2;
        return 3;
    }

    // ---- 体温：基线偏差值 ±°C 折线（0.0 基准、红蓝双向填充） ----

    private void showTemp(HealthSnapshot s) {
        int count = periodCount();
        List<Sample> samples = samplesAcross(Sample.TEMPERATURE, count);
        Range range = rangeOfSamples(samples, true);
        if (range.n == 0) { emptyCore(s, HealthMetrics.TEMPERATURE); return; }
        double value = summaryValue(s, HealthMetrics.TEMPERATURE);
        Double baseline = effectiveBaseline(s, HealthMetrics.TEMPERATURE);
        HealthInsight.Trend trend = HealthInsight.trend(HealthMetrics.TEMPERATURE, value, baseline);
        String baselineLine = baseline == null ? HealthInsight.progressText(collectedDays(HealthMetrics.TEMPERATURE))
                : "基线 " + String.format(Locale.ROOT, "%.2f°C", baseline) + " · 较基线 "
                + HealthInsight.deltaText(HealthMetrics.TEMPERATURE, trend.delta);
        addSummaryCard(HealthInsight.periodLabel(period) + "平均体温", String.format(Locale.ROOT, "%.2f", value), "°C",
                trend, baselineLine, baseline == null ? "收集历史基线后显示 ±°C 偏差曲线" : "偏离基线 " + HealthInsight.deltaText(HealthMetrics.TEMPERATURE, value - baseline));

        TempDeviationChart chart = period == 0
                ? TempDeviationChart.day(this, s.today == null ? Collections.emptyList() : s.today.get(Sample.TEMPERATURE),
                        baseline == null ? 0 : baseline)
                : TempDeviationChart.period(this, recentDays, count, baseline == null ? 0 : baseline);
        mainChart = chart;
        addChartCard("体温基线偏差（±°C）", chart, 220,
                new LegendItem(Ui.DANGER, "高于基线"),
                new LegendItem(HealthTokens.spo2(), "低于基线"),
                new LegendItem(Ui.TEXT3, "0.0 基线"));

        double minDev = Double.MAX_VALUE, maxDev = -Double.MAX_VALUE;
        if (baseline != null) {
            for (Sample sm : samples) {
                if (sm.value <= 0) continue;
                double dev = sm.value - baseline;
                minDev = Math.min(minDev, dev);
                maxDev = Math.max(maxDev, dev);
            }
        }
        addStatsGrid(new String[][]{
                {"最低", String.format(Locale.ROOT, "%.2f°C", range.min)},
                {"平均", String.format(Locale.ROOT, "%.2f°C", value)},
                {"最高", String.format(Locale.ROOT, "%.2f°C", range.max)},
                {"基线体温", baseline == null ? "—" : String.format(Locale.ROOT, "%.2f°C", baseline)}
        });

        LinearLayout bd = ui.col();
        bd.addView(plainRow("基线体温", baseline == null ? "—" : String.format(Locale.ROOT, "%.2f°C", baseline)));
        bd.addView(plainRow("当前偏差", baseline == null ? "—" : HealthInsight.deltaText(HealthMetrics.TEMPERATURE, value - baseline)));
        bd.addView(plainRow("最大正偏", baseline == null || maxDev == -Double.MAX_VALUE ? "—" : HealthInsight.deltaText(HealthMetrics.TEMPERATURE, maxDev)));
        bd.addView(plainRow("最大负偏", baseline == null || minDev == Double.MAX_VALUE ? "—" : HealthInsight.deltaText(HealthMetrics.TEMPERATURE, minDev)));
        addBreakdownCard("基线偏差拆解", bd);
        addInsightCard(HealthInsight.insight(HealthMetrics.TEMPERATURE, value, baseline, range.min(), range.max()));
    }

    // ---- 血氧：夜间散点/阶梯线 + 95–100% 安全区 + <90% 红点 ----

    private void showSpo2(HealthSnapshot s) {
        int count = periodCount();
        List<Sample> samples = samplesAcross(Sample.SPO2, count);
        Range range = rangeOfSamples(samples, true);
        if (range.n == 0) { emptyCore(s, HealthMetrics.SPO2); return; }
        double value = summaryValue(s, HealthMetrics.SPO2);
        Double baseline = effectiveBaseline(s, HealthMetrics.SPO2);
        HealthInsight.Trend trend = HealthInsight.trend(HealthMetrics.SPO2, value, baseline);
        String baselineLine = baseline == null ? HealthInsight.progressText(collectedDays(HealthMetrics.SPO2))
                : "基线 " + HealthMetrics.number(baseline) + "% · 较基线 " + HealthInsight.deltaText(HealthMetrics.SPO2, trend.delta);
        addSummaryCard(HealthInsight.periodLabel(period) + "平均血氧", HealthMetrics.number(value), "%",
                trend, baselineLine, "安全区 95–100% · 最低 " + HealthMetrics.number(range.min) + "%");

        Spo2NightChart chart = period == 0
                ? Spo2NightChart.day(this, s.today == null ? Collections.emptyList() : s.today.get(Sample.SPO2))
                : Spo2NightChart.period(this, recentDays, count);
        mainChart = chart;
        addChartCard("夜间血氧散点 / 阶梯线", chart, 220,
                new LegendItem(HealthTokens.spo2(), "血氧"),
                new LegendItem(MonetPalette.alpha(HealthTokens.spo2(), 0.25f), "95–100% 安全区"),
                new LegendItem(Ui.DANGER, "<90% 警示"));

        int low90 = 0, mid = 0, safe = 0;
        for (Sample sm : samples) {
            if (sm.value <= 0) continue;
            if (sm.value < 90) low90++;
            else if (sm.value < 95) mid++;
            else safe++;
        }
        addStatsGrid(new String[][]{
                {"最低", HealthMetrics.number(range.min) + "%"},
                {"平均", HealthMetrics.number(value) + "%"},
                {"最高", HealthMetrics.number(range.max) + "%"},
                {"低于90次数", period == 0 ? low90 + " 次" : low90 + " 条"}
        });

        int total = safe + mid + low90;
        LinearLayout bd = ui.col();
        ShareBarView share = new ShareBarView(this,
                new ShareBarView.Seg("安全区", HealthTokens.spo2(), safe),
                new ShareBarView.Seg("临界", Ui.WARNING, mid),
                new ShareBarView.Seg("偏低", Ui.DANGER, low90));
        bd.addView(share, -1, ui.dp(16));
        ui.gap(bd, 10);
        bd.addView(breakdownRow("安全区 95–100%", safe + " 条 · " + pct(safe, total), HealthTokens.spo2(),
                total <= 0 ? -1 : safe / (double) total));
        bd.addView(breakdownRow("临界 90–94%", mid + " 条 · " + pct(mid, total), Ui.WARNING,
                total <= 0 ? -1 : mid / (double) total));
        bd.addView(breakdownRow("偏低 <90%", low90 + " 条 · " + pct(low90, total), Ui.DANGER,
                total <= 0 ? -1 : low90 / (double) total));
        addBreakdownCard("血氧分布拆解", bd);
        addInsightCard(HealthInsight.insight(HealthMetrics.SPO2, value, baseline, range.min(), range.max()));
    }

    // ================= 其它指标（保持原有功能不回退） =================

    private void addBigNumber(LinearLayout parent, String caption, String number, String unit) {
        parent.addView(ui.text(caption, 13, Ui.TEXT2, false));
        ui.gap(parent, 2);
        LinearLayout row = ui.row();
        row.setGravity(Gravity.BOTTOM);
        TextView num = ui.text(number, 34, number.equals("—") ? Ui.TEXT3 : Ui.TEXT, true);
        tabular(num);
        row.addView(num);
        if (unit != null && !unit.isEmpty() && !number.equals("—")) {
            row.addView(ui.text(" " + unit, 14, Ui.TEXT2, false));
        }
        row.addView(ui.text("   按住图表左右拖动查看时间与数值", 10, Ui.TEXT3, false));
        parent.addView(row);
    }

    private void showSteps(HealthSnapshot s) {
        List<Sample> detail = s.today == null ? Collections.emptyList() : s.today.get(Sample.STEPS);
        List<Sample> total = s.today == null ? Collections.emptyList() : s.today.get(Sample.STEPS_TOTAL);
        Long steps = s.steps;
        if (steps == null && detail.isEmpty() && total.isEmpty()) {
            emptyCard("当日无数据", "当天没有步数记录。连接戒指并同步后可查看当日步数。");
            return;
        }
        LinearLayout card = mainCard();
        addBigNumber(card, "当日总步数", steps == null ? "—" : String.valueOf(steps), "步");
        ui.gap(card, 8);
        if (!detail.isEmpty()) {
            BarChart bar = new BarChart(this, HealthPage.hourlySteps(detail), HealthTokens.activity(), 0, "暂无分时步数").scrub("步数", "步/时");
            mainChart = bar;
            card.addView(bar, -1, ui.dp(180));
            ui.gap(card, 4);
            card.addView(ui.text("按小时汇总 · 可左右拖动查看每小时步数", 11, Ui.TEXT3, false));
        } else {
            card.addView(ui.text("戒指只返回了当日总步数，暂无分时数据。", 12, Ui.TEXT3, false));
        }
        content.addView(card);
        ui.gap(content, 10);

        final int target = DerivedMetrics.STEPS_TARGET;
        content.addView(tripleCard("总计", "", HealthTokens.activity(), steps == null ? "—" : steps + " 步",
                "目标", "", Ui.TEXT2, target + " 步",
                "达成", "", Ui.TEXT2, steps == null ? "—" : Math.round(steps * 100f / target) + "%"));
        ui.gap(content, 14);
    }

    private void showDistance(HealthSnapshot s) {
        if (s.steps == null) { emptyCard("当日无数据", "当天没有步数记录，无法估算里程。"); return; }
        double height = UserProfile.heightCm(this);
        LinearLayout card = mainCard();
        addBigNumber(card, "估算里程", String.format(Locale.ROOT, "%.2f", s.distanceKm), "km");
        ui.gap(card, 8);
        BarChart bar = new BarChart(this, DerivedMetrics.hourlyDistance(s.today, height), HealthTokens.activity(), 0, "暂无分时数据").scrub("里程", "km");
        mainChart = bar;
        card.addView(bar, -1, ui.dp(180));
        ui.gap(card, 4);
        card.addView(ui.text("由步数 × 步长（0.415 × 身高）按小时估算", 11, Ui.TEXT3, false));
        content.addView(card);
        ui.gap(content, 10);
        content.addView(tripleCard("步长", "", HealthTokens.activity(), String.format(Locale.ROOT, "%.2f m", DerivedMetrics.strideMeters(height)),
                "目标", "", Ui.TEXT2, String.format(Locale.ROOT, "%.1f km", DerivedMetrics.DISTANCE_TARGET_KM),
                "达成", "", Ui.TEXT2, Math.round(DerivedMetrics.distanceProgress(s.distanceKm) * 100) + "%"));
        ui.gap(content, 14);
    }

    private void showCalories(HealthSnapshot s) {
        if (s.steps == null) { emptyCard("当日无数据", "当天没有步数记录，无法估算热量。"); return; }
        double weight = UserProfile.weightKg(this);
        LinearLayout card = mainCard();
        addBigNumber(card, "估算活动消耗", String.valueOf(Math.round(s.calories)), "kcal");
        ui.gap(card, 8);
        BarChart bar = new BarChart(this, DerivedMetrics.hourlyCalories(s.today, weight), HealthTokens.activity(), 0, "暂无分时数据").scrub("热量", "kcal");
        mainChart = bar;
        card.addView(bar, -1, ui.dp(180));
        ui.gap(card, 4);
        card.addView(ui.text("由步数 × 体重(kg) × 0.0005 按小时估算", 11, Ui.TEXT3, false));
        content.addView(card);
        ui.gap(content, 10);
        content.addView(tripleCard("体重", "", HealthTokens.activity(), String.format(Locale.ROOT, "%.0f kg", weight),
                "目标", "", Ui.TEXT2, String.format(Locale.ROOT, "%.0f kcal", DerivedMetrics.CALORIES_TARGET),
                "达成", "", Ui.TEXT2, Math.round(DerivedMetrics.caloriesProgress(s.calories) * 100) + "%"));
        ui.gap(content, 14);
    }

    private void showActivityScore(HealthSnapshot s) {
        if (s.steps == null) { emptyCard("当日无数据", "当天没有活动记录，无法计算活动得分。"); return; }
        LinearLayout card = mainCard();
        addBigNumber(card, "活动得分（三环完成度）", String.valueOf(s.activityScore), "/ 100");
        ui.gap(card, 10);
        ActivityRingsView rings = new ActivityRingsView(this,
                (float) DerivedMetrics.stepsProgress(s.steps),
                s.distanceKm == null ? -1f : (float) DerivedMetrics.distanceProgress(s.distanceKm),
                s.calories == null ? -1f : (float) DerivedMetrics.caloriesProgress(s.calories),
                String.valueOf(s.steps), "步数");
        LinearLayout ringRow = ui.row();
        ringRow.setGravity(Gravity.CENTER_HORIZONTAL);
        ringRow.addView(rings, ui.dp(132), ui.dp(132));
        card.addView(ringRow);
        ui.gap(card, 8);
        card.addView(ui.text("步数 50% · 里程 25%（估算） · 热量 25%（估算）；目标 5000 步 / 3 km / 300 kcal", 11, Ui.TEXT3, false));
        content.addView(card);
        ui.gap(content, 10);
        content.addView(tripleCard("步数达成", "", HealthTokens.activity(), Math.round(DerivedMetrics.stepsProgress(s.steps) * 100) + "%",
                "里程达成", "", HealthTokens.activity(), Math.round(DerivedMetrics.distanceProgress(s.distanceKm) * 100) + "%",
                "热量达成", "", HealthTokens.activity(), Math.round(DerivedMetrics.caloriesProgress(s.calories) * 100) + "%"));
        ui.gap(content, 14);
    }

    private void showEmotion(HealthSnapshot s) {
        EmotionEngine.EmotionDay e = s.emotion;
        LinearLayout card = mainCard();
        if (!e.hasData) {
            card.addView(ui.text("当日暂无数据", 15, Ui.TEXT, true));
            ui.gap(card, 4);
            card.addView(ui.text("当天没有可用于 AI 情绪估算的本地健康数据（HRV / 静息心率 / 睡眠 / 压力 / 步数）。同步戒指后自动生成，不造数据。", 13, Ui.TEXT2, false));
            content.addView(card);
            ui.gap(content, 14);
            return;
        }
        LinearLayout head = ui.row();
        EmotionFaceView face = new EmotionFaceView(this);
        face.setMood(e.face);
        head.addView(face, ui.dp(72), ui.dp(72));
        ui.gap(head, 14);
        LinearLayout texts = ui.col();
        texts.addView(ui.text("今日心情 · " + e.label + "（" + e.polarity + "）", 13, Ui.TEXT2, false));
        texts.addView(ui.text(String.format(Locale.ROOT, "%.1f", e.score), 34, Ui.TEXT, true));
        texts.addView(ui.text("满分 5 分 · AI 估算", 11, Ui.TEXT3, false));
        ui.flex(head, texts);
        card.addView(head);
        ui.gap(card, 10);
        card.addView(ui.text("全天情绪曲线（0–5 分，可左右拖动）", 12, Ui.TEXT2, false));
        ui.gap(card, 4);
        card.addView(new EmotionChartView(this, e.slots), -1, ui.dp(160));
        ui.gap(card, 8);
        card.addView(ui.text("全天情绪分布（48 槽 · 30 分钟/槽）", 12, Ui.TEXT2, false));
        ui.gap(card, 4);
        card.addView(new MoodStripView(this, e.slots), -1, ui.dp(14));
        ui.gap(card, 8);
        if (e.hasStress) {
            card.addView(ui.text("今日压力指数  平均 " + Math.round(e.stressAvg) + " · 范围 "
                    + Math.round(e.stressMin) + "–" + Math.round(e.stressMax), 13, Ui.TEXT, true));
            float[] hourly = s.today == null ? new float[24] : HealthPage.hourlyAverage(s.today.get(Sample.PRESSURE));
            card.addView(MiniChartView.bars(this, hourly, HealthTokens.pressure(), "压力", "", 100, "今日暂无压力记录"), -1, ui.dp(72));
            ui.gap(card, 6);
        }
        card.addView(ui.text(e.basis, 11, Ui.TEXT3, false));
        ui.gap(card, 3);
        card.addView(ui.text(e.note, 11, Ui.TEXT3, false));
        content.addView(card);
        ui.gap(content, 10);
        if (!e.period.isEmpty()) {
            content.addView(tripleCard("情绪分", "", Ui.SUCCESS, String.format(Locale.ROOT, "%.1f", e.score),
                    "极性", "", Ui.PRIMARY, e.polarity,
                    "峰值时段", "", Ui.WARNING, e.period.replace("情绪较好时段 ", "")));
            ui.gap(content, 14);
        }
    }

    private void showSport(HealthSnapshot s) {
        List<DerivedMetrics.SportSession> sports = DerivedMetrics.sports(s.today);
        LinearLayout card = mainCard();
        card.addView(ui.text("今日运动记录（AI 估算）", 13, Ui.TEXT2, false));
        ui.gap(card, 6);
        if (sports.isEmpty()) {
            card.addView(ui.text("当日未检测到运动记录", 15, Ui.TEXT, true));
            ui.gap(card, 4);
            card.addView(ui.text("检测规则：步数分桶步频 ≥13 步/分 → 步行、≥50 步/分 → 跑步（合并间隔 ≤20 分钟的相邻桶）；心率 ≥110 bpm 持续 ≥12 分钟 → 运动。戒指没有踏频/速度传感器，不推断骑行。", 12, Ui.TEXT2, false));
        } else {
            for (DerivedMetrics.SportSession sp : sports) {
                LinearLayout row = ui.row();
                ui.pad(row, 2, 8);
                row.addView(new GlyphView(this, "sport", HealthTokens.activity(), 18));
                ui.gap(row, 10);
                LinearLayout t = ui.col();
                t.addView(ui.text(sp.type, 15, Ui.TEXT, true));
                t.addView(ui.text(sp.detail, 12, Ui.TEXT2, false));
                ui.flex(row, t);
                card.addView(row);
            }
            ui.gap(card, 4);
            card.addView(ui.text("AI 估算：由步数分桶步频与心率阈值检测，仅作活动回顾参考。", 11, Ui.TEXT3, false));
        }
        content.addView(card);
        ui.gap(content, 14);
    }

    private void showCycle() {
        CycleTracker.Status st = CycleTracker.status(this, date);
        LinearLayout card = mainCard();
        card.addView(ui.text("周期（本地手动记录）", 13, Ui.TEXT2, false));
        ui.gap(card, 6);
        if (st == null) {
            card.addView(ui.text("尚未录入", 16, Ui.TEXT, true));
            ui.gap(card, 4);
            card.addView(ui.text("戒指不采集生理周期数据，也不会推测。请手动录入上次经期开始日与周期长度（仅保存在本机）。", 12, Ui.TEXT2, false));
            ui.gap(card, 10);
            Button set = ui.button("把今天设为经期开始日", true, () -> {
                CycleTracker.set(this, LocalDate.now(), CycleTracker.length(this));
                render();
            });
            card.addView(set);
        } else {
            addBigNumber(card, "周期第 " + st.cycleDay + " 天", "距离下次预计 " + st.daysToNext + " 天", "");
            ui.gap(card, 6);
            card.addView(ui.text("阶段：" + st.phase() + " · 周期长度 " + st.length + " 天 · 上次开始 " + st.lastStart, 12, Ui.TEXT2, false));
            ui.gap(card, 10);
            LinearLayout btns = ui.row();
            Button reset = ui.button("重新从今天开始", false, () -> {
                CycleTracker.set(this, LocalDate.now(), CycleTracker.length(this));
                render();
            });
            ui.flex(btns, reset);
            ui.gap(btns, 8);
            Button clear = ui.button("清除记录", false, () -> {
                CycleTracker.clear(this);
                render();
            });
            ui.flex(btns, clear);
            card.addView(btns);
        }
        content.addView(card);
        ui.gap(content, 8);
        content.addView(ui.text("说明：仅用于个人记录与趋势回顾，不作医疗诊断；数据只保存在本机。", 11, Ui.TEXT3, false));
        ui.gap(content, 14);
    }

    // ---- 公共尾部 ----

    private View tripleCard(String l1, String arrow1, int c1, String v1,
                            String l2, String arrow2, int c2, String v2,
                            String l3, String arrow3, int c3, String v3) {
        LinearLayout card = ui.row();
        card.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 18 : 22));
        ui.pad(card, 8, 12);
        card.setGravity(Gravity.TOP);
        card.addView(tripleColumn(l1, arrow1, c1, v1), new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(tripleColumn(l2, arrow2, c2, v2), new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(tripleColumn(l3, arrow3, c3, v3), new LinearLayout.LayoutParams(0, -2, 1));
        return card;
    }

    private View tripleColumn(String label, String arrow, int color, String value) {
        LinearLayout col = ui.col();
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout head = ui.row();
        head.addView(ui.text(label, 12, Ui.TEXT2, false));
        if (arrow != null && !arrow.isEmpty()) {
            ui.gap(head, 3);
            head.addView(ui.text(arrow, 12, color, true));
        }
        col.addView(head);
        ui.gap(col, 3);
        col.addView(ui.text(value, 16, Ui.TEXT, true));
        return col;
    }

    private void monitoringRow() {
        RingSession session = RingSession.get(this);
        boolean ready = session.state() == RingClient.State.READY;
        LinearLayout row = ui.row();
        ui.pad(row, 14, 12);
        ui.click(row, () -> {
            if (session.state() == RingClient.State.READY) {
                MonitoringDialog.show(this, session.client);
            } else {
                android.widget.Toast.makeText(this, "请先在「我的」连接戒指", android.widget.Toast.LENGTH_LONG).show();
            }
        }, Ui.CARD, Ui.APPLE ? 16 : 20);
        row.addView(new GlyphView(this, "gauge", ready ? Ui.PRIMARY : Ui.TEXT3, 18));
        ui.gap(row, 10);
        LinearLayout texts = ui.col();
        texts.addView(ui.text("定时监测", 15, Ui.TEXT, true));
        texts.addView(ui.text(ready ? "查看并设置戒指各指标的监测开关与采样间隔" : "连接戒指后可查看定时监测设置", 11, Ui.TEXT2, false));
        ui.flex(row, texts);
        if (ready) row.addView(new GlyphView(this, "chevron_right", Ui.TEXT3, 16));
        else row.addView(ui.text("未连接", 12, Ui.TEXT3, true));
        ui.gap(content, 10);
        content.addView(row);
    }

    private void measureButton() {
        if (!ManualMeasure.measurable(metricId)) {
            // 无已确认手动测量协议的指标：保持原有禁用占位。
            Button b = ui.button("立即测量（后续版本开放）", true, () -> {});
            ui.enable(b, false);
            ui.gap(content, 10);
            content.addView(b, new LinearLayout.LayoutParams(-1, ui.dp(48)));
            return;
        }
        Button b = ui.button("立即测量", true, this::openSingleMeasure);
        ui.gap(content, 10);
        content.addView(b, new LinearLayout.LayoutParams(-1, ui.dp(48)));
    }

    /** T17：单项测量入口，经 ManualMeasureController 走 0x69/0x6A 对应 type。 */
    private void openSingleMeasure() {
        RingSession session = RingSession.get(this);
        if (session.state() != RingClient.State.READY) {
            android.widget.Toast.makeText(this, "请先在「我的」连接戒指", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        ManualMeasurePanel.show(this, ManualMeasure.Session.single(metricId),
                new ManualMeasureController(session, this));
    }

    private void emptyCard(String title, String detail) {
        LinearLayout card = mainCard();
        card.addView(ui.text(title, 16, Ui.TEXT, true));
        ui.gap(card, 6);
        card.addView(ui.text(detail, 13, Ui.TEXT2, false));
        content.addView(card);
        ui.gap(content, 10);
    }

    private void footer() {
        ui.gap(content, 14);
        content.addView(ui.text("数据来自戒指同步的本地记录与本地估算；无数据时段不会连线或补值。", 11, Ui.TEXT3, false));
        ui.gap(content, 4);
        content.addView(ui.text("数据仅供健康参考，非医疗器械，不作为医疗诊断依据。", 11, Ui.TEXT3, false));
        ui.gap(content, 18);
    }

    private static String formatHours(Double minutes) {
        if (minutes == null) return "—";
        double hours = minutes / 60.0;
        return String.format(Locale.ROOT, "%.1f 小时", hours);
    }

    private static String pct(double part, long total) {
        return total <= 0 ? "0%" : Math.round(part * 100.0 / total) + "%";
    }

    private static String pct(int part, int total) {
        return total <= 0 ? "0%" : Math.round(part * 100.0 / total) + "%";
    }

    static String stage(double v) {
        switch ((int) v) {
            case 2: return "浅睡";
            case 3: return "深睡";
            case 4: return "REM";
            case 5: return "清醒";
            default: return "未分期";
        }
    }

    /** A/C 详情：近 7 日趋势，可左右拖动；参考带按预览。压力带子为放松区 0–30 分级，不是医学基线。 */
    private void addSevenDayReference(HealthSnapshot s) {
        if (!UiScheme.alternate(this)) return;
        if (!(HealthMetrics.SLEEP.equals(metricId) || HealthMetrics.HEART_RATE.equals(metricId)
                || HealthMetrics.HRV.equals(metricId) || HealthMetrics.PRESSURE.equals(metricId)
                || HealthMetrics.SPO2.equals(metricId) || HealthMetrics.TEMPERATURE.equals(metricId))) return;
        java.util.ArrayList<Double> values = new java.util.ArrayList<>();
        java.util.ArrayList<String> labels = new java.util.ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            DayLog day = i < recentDays.size() ? recentDays.get(i) : null;
            Double v = HealthInsight.dailyValue(day, metricId);
            if (HealthMetrics.SLEEP.equals(metricId) && v != null) v = v / 60.0;
            values.add(v);
            LocalDate d = date.minusDays(i);
            labels.add(d.getMonthValue() + "/" + d.getDayOfMonth());
        }
        boolean pressure = HealthMetrics.PRESSURE.equals(metricId);
        HealthReferences.Band band = pressure ? null : HealthReferences.band(this, metricId);
        boolean hasBand = pressure || band != null;
        double low = pressure ? 0 : (band == null ? 0 : band.low);
        double high = pressure ? 30 : (band == null ? 0 : band.high);
        String label = pressure ? "放松区 0–30（分级）" : (band == null ? "无参考区间" : "参考 " + band.text);
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(card, 14, 12);
        card.addView(ui.text("近 7 日趋势", 15, Ui.TEXT, true));
        ui.gap(card, 2);
        card.addView(ui.text(label + " · 左右拖动查看某一天", 11, Ui.TEXT3, false));
        ui.gap(card, 6);
        SevenDayTrendView chart = new SevenDayTrendView(this);
        String unit = HealthMetrics.SLEEP.equals(metricId) ? "小时" : HealthMetrics.unit(metricId);
        if (pressure) unit = "分";
        chart.set(values, labels, hasBand, low, high, label, HealthTokens.metricColor(metricId), unit);
        card.addView(chart, -1, ui.dp(168));
        ui.gap(content, 10);
        content.addView(card);
    }
}
