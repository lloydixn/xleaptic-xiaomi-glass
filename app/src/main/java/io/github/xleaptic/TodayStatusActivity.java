package io.github.xleaptic;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import io.github.xleaptic.protocol.Sample;

/**
 * 今日状态子页（v0.6）：首页顶部「今日状态概览」hero 点按进入，时间卷轴只在这里出现。
 * 结构：评分大环 + 等级/依据/权重覆盖 → 评分构成（每项 原始值 · 基线 · 单项分 · 权重 · 状态词）→
 * 血氧/体温封顶说明（如有）→ 24 小时时间卷轴（可拖动 scrub、光晕游标、此刻快照、关注时刻定位）→
 * 今日情绪/压力曲线 → 脚注。全部来自 {@link HealthSnapshot}（本地数据 + 确定性估算）。
 */
public final class TodayStatusActivity extends Activity {
    static final String EXTRA_DATE = "date", EXTRA_RING = "ring", EXTRA_FOCUS_MINUTE = "focus_minute";

    private Ui ui;
    private LinearLayout content;
    private LocalDate date;
    private String ring;
    private int focusMinute = -1;
    private boolean closed;
    private long loadToken;
    private HealthSnapshot snapshot;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ThemeEngine.apply(this);
        ui = new Ui(this);
        Intent intent = getIntent();
        String rawDate = intent == null ? null : intent.getStringExtra(EXTRA_DATE);
        try {
            date = rawDate == null ? LocalDate.now() : LocalDate.parse(rawDate);
        } catch (RuntimeException e) {
            date = LocalDate.now();
        }
        ring = intent == null ? null : intent.getStringExtra(EXTRA_RING);
        if (ring == null || ring.isEmpty()) ring = getSharedPreferences("device", MODE_PRIVATE).getString("address", "");
        focusMinute = intent == null ? -1 : intent.getIntExtra(EXTRA_FOCUS_MINUTE, -1);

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
        LinearLayout top = ui.row();
        ui.pad(top, 12, 10);
        TextView back = ui.text("‹ 健康", 15, Ui.PRIMARY, true);
        ui.pad(back, 8, 8);
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView title = ui.text("今日状态", 18, Ui.TEXT, true);
        title.setGravity(Gravity.CENTER);
        ui.flex(top, title);
        ui.gap(top, 8);
        top.addView(tag("AI 估算", Ui.PRIMARY));
        ui.gap(top, 8);
        TextView more = ui.text("···", 20, Ui.TEXT2, true);
        ui.pad(more, 10, 4);
        more.setContentDescription("状态评分说明");
        more.setOnClickListener(v -> infoDialog());
        top.addView(more);
        root.addView(top);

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
        if (ThemeEngine.ensure(this)) return;
        if (snapshot == null) render();
    }

    @Override protected void onDestroy() {
        closed = true;
        loadToken++;
        super.onDestroy();
    }

    private void infoDialog() {
        Ui.dialog(this).setTitle("今日状态评分 · 口径")
                .setMessage("本地多数据综合估算，仅作趋势参考，非医疗诊断。\n\n"
                        + "多数据综合评分（非算术平均）：\n"
                        + "· 加权几何平均 exp(Σw·ln s / Σw)，低分项影响被放大；缺失项不补中性值，按可用权重重归一；\n"
                        + "· 可用权重需 ≥ 65% 且包含生理项（HRV 或静息心率），否则显示「校准中」；\n"
                        + "· 基线 = 最近 2 天（不含今天）的日级均值；不足 2 天用已有天数，无历史则该项校准中；\n"
                        + "· HRV 取对数后按 z 分段映射（−2.5→10 … 0→90 … 0.5→95），静息心率反向映射并 clamp 在 ±2.5；\n"
                        + "· 睡眠时长沿用 Open Wearables 时长 sigmoid（7–9h 满分，过睡下限 50）；\n"
                        + "· 血氧最低 <90% 总分封顶 55、90–93% 封顶 75；体温偏离基线 ≥0.5°C 封顶 75。\n\n"
                        + "结构参考 EffortSignal Readiness、Open Wearables（MIT）与 Summit Recovery，仅用于观察个人趋势，不作医疗诊断。")
                .setPositiveButton("知道了", null).show();
    }

    private void render() {
        if (closed) return;
        final long token = ++loadToken;
        content.removeAllViews();
        LinearLayout loading = ui.card();
        loading.addView(ui.text("正在计算今日状态…", 13, Ui.TEXT3, false));
        content.addView(loading);
        final LocalDate dayDate = date;
        final String ringKey = ring == null ? "" : ring;
        final SyncRuntime runtime = SyncRuntime.get(this);
        final double height = UserProfile.heightCm(this), weight = UserProfile.weightKg(this);
        runtime.storage.execute(() -> {
            try {
                HealthSnapshot loaded = HealthSnapshot.load(runtime.db, ringKey, dayDate, height, weight);
                runOnUiThread(() -> {
                    if (closed || token != loadToken) return;
                    snapshot = loaded;
                    show(loaded);
                });
            } catch (RuntimeException e) {
                runOnUiThread(() -> {
                    if (closed || token != loadToken) return;
                    content.removeAllViews();
                    LinearLayout card = ui.card();
                    card.addView(ui.text("读取失败", 15, Ui.TEXT, true));
                    ui.gap(card, 4);
                    card.addView(ui.text("无法读取本地记录 · " + e.getMessage(), 12, Ui.TEXT2, false));
                    content.addView(card);
                });
            }
        });
    }

    private void show(HealthSnapshot s) {
        content.removeAllViews();

        // ---- 评分大环 ----
        LinearLayout hero = ui.col();
        hero.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 22 : 26));
        ui.pad(hero, 16, 16);
        hero.setGravity(Gravity.CENTER_HORIZONTAL);
        ScoreRingView ringView = new ScoreRingView(this);
        ringView.setScore(s.score.hasScore ? s.score.total : -1, s.score.grade);
        hero.addView(ringView, ui.dp(168), ui.dp(168));
        ui.gap(hero, 8);
        hero.addView(ui.text(s.score.grade, 22, s.score.hasScore ? Ui.TEXT : Ui.TEXT2, true));
        ui.gap(hero, 4);
        TextView summary = ui.text(s.score.summary, 13, Ui.TEXT2, false);
        summary.setGravity(Gravity.CENTER);
        hero.addView(summary);
        ui.gap(hero, 6);
        hero.addView(ui.text(s.score.evidenceText(), 12, Ui.TEXT3, false));
        if (s.input.baseDays > 0) {
            hero.addView(ui.text("基线窗口：近 2 日（不含今天）实际使用 " + Math.min(2, s.input.baseDays) + " 天日级均值", 11, Ui.TEXT3, false));
        }
        hero.addView(ui.text("仅用于观察个人趋势，不作医疗诊断", 10, Ui.TEXT3, false));
        content.addView(hero);
        ui.gap(content, 14);

        // ---- 评分构成 ----
        section("评分构成 · 多数据综合（非平均值）");
        for (TodayScore.Factor f : s.score.factors) {
            content.addView(factorRow(f));
            ui.gap(content, 8);
        }
        if (s.score.capNote != null && s.score.hasScore) {
            LinearLayout cap = ui.row();
            ui.pad(cap, 12, 10);
            cap.setBackground(ui.shape(MonetPalette.alpha(Ui.WARNING, Ui.DARK ? 0.20f : 0.12f), 14));
            cap.addView(new GlyphView(this, "shield", Ui.WARNING, 16));
            ui.gap(cap, 8);
            cap.addView(ui.text("次要项封顶：" + s.score.capNote, 12, Ui.TEXT, false));
            content.addView(cap);
            ui.gap(content, 8);
        }
        content.addView(ui.text("几何平均：总分 = exp(Σ w·ln s / Σ w)，仅计入可用项；门槛：可用权重 ≥65% 且含 HRV 或静息心率。", 10, Ui.TEXT3, false));
        ui.gap(content, 16);

        // ---- 24 小时时间卷轴 ----
        section("24 小时时间卷轴");
        LinearLayout ribbonCard = ui.col();
        ribbonCard.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 22 : 26));
        ui.pad(ribbonCard, 16, 14);
        LinearLayout hintRow = ui.row();
        hintRow.addView(ui.text("按住左右拖动查看此刻快照", 12, Ui.TEXT2, false));
        ui.flex(hintRow, new View(this));
        hintRow.addView(ui.text("松手保留游标", 10, Ui.TEXT3, false));
        ribbonCard.addView(hintRow);
        ui.gap(ribbonCard, 6);
        TimelineRibbonView ribbon = new TimelineRibbonView(this);
        ribbon.setData(s.today == null ? null : s.today, s.moments);
        ribbonCard.addView(ribbon, -1, ui.dp(228));
        ui.gap(ribbonCard, 10);

        // 此刻快照小卡
        LinearLayout snapCard = ui.col();
        snapCard.setBackground(ui.shape(Ui.CARD2, Ui.APPLE ? 16 : 18));
        ui.pad(snapCard, 12, 10);
        LinearLayout snapTop = ui.row();
        snapTop.addView(new GlyphView(this, "pulse", Ui.PRIMARY, 14));
        ui.gap(snapTop, 6);
        TextView snapTime = ui.text("此刻快照", 13, Ui.TEXT, true);
        snapTop.addView(snapTime);
        snapCard.addView(snapTop);
        ui.gap(snapCard, 3);
        TextView snapText = ui.text("左右拖动卷轴，或点按下方关注时刻定位", 12, Ui.TEXT2, false);
        snapCard.addView(snapText);
        ribbonCard.addView(snapCard);
        ribbon.setListener((minute, time, snapshotText) -> {
            snapTime.setText("此刻快照 · " + time);
            snapText.setText(snapshotText);
        });

        // 关注时刻定位 chips
        if (!s.moments.isEmpty()) {
            ui.gap(ribbonCard, 8);
            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = ui.row();
            for (TodayMoments.Moment m : s.moments) {
                LinearLayout chip = ui.row();
                chip.setBackground(ui.shape(Ui.CARD2, Ui.APPLE ? 16 : 18));
                ui.pad(chip, 12, 10);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = ui.dp(6);
                chip.setLayoutParams(lp);
                View dot = new View(this);
                android.graphics.drawable.GradientDrawable oval = new android.graphics.drawable.GradientDrawable();
                oval.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                oval.setColor(momentColor(m.level));
                dot.setBackground(oval);
                chip.addView(dot, ui.dp(7), ui.dp(7));
                ui.gap(chip, 5);
                chip.addView(ui.text(m.time() + " " + m.title, 12, Ui.TEXT, true));
                ui.click(chip, () -> {
                    ribbon.setCursorMinute(m.minuteOfDay);
                    snapTime.setText("此刻快照 · " + m.time());
                    snapText.setText(m.title + " · " + m.detail + "\n" + ribbon.snapshot(m.minuteOfDay));
                }, Ui.CARD2, Ui.APPLE ? 16 : 18);
                chip.setContentDescription(m.time() + " " + m.title + "，点按在卷轴定位");
                chips.addView(chip);
            }
            hsv.addView(chips);
            ribbonCard.addView(hsv);
        }
        content.addView(ribbonCard);
        ui.gap(content, 14);

        // ---- 今日情绪 / 压力曲线 ----
        section("今日情绪与压力（AI 估算）");
        LinearLayout emoCard = ui.col();
        emoCard.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 22 : 26));
        ui.pad(emoCard, 16, 14);
        EmotionEngine.EmotionDay e = s.emotion;
        LinearLayout emoHead = ui.row();
        EmotionFaceView face = new EmotionFaceView(this);
        face.setMood(e.hasData ? e.face : EmotionEngine.NEUTRAL);
        emoHead.addView(face, ui.dp(44), ui.dp(44));
        ui.gap(emoHead, 10);
        LinearLayout emoT = ui.col();
        emoT.addView(ui.text(e.hasData ? e.label + " · " + e.polarity : "暂无数据", 17, Ui.TEXT, true));
        emoT.addView(ui.text(e.hasData ? String.format(Locale.ROOT, "%.1f / 5 · ", e.score) + e.period : "同步戒指后生成 AI 情绪估算", 11, Ui.TEXT2, false));
        ui.flex(emoHead, emoT);
        emoCard.addView(emoHead);
        ui.gap(emoCard, 6);
        emoCard.addView(new EmotionChartView(this, e.slots), -1, ui.dp(122));
        ui.gap(emoCard, 6);
        MoodStripView strip = new MoodStripView(this, e.slots);
        emoCard.addView(strip, -1, ui.dp(12));
        ui.gap(emoCard, 6);
        if (e.hasStress) {
            emoCard.addView(ui.text("今日压力指数  平均 " + Math.round(e.stressAvg) + " · 范围 "
                    + Math.round(e.stressMin) + "–" + Math.round(e.stressMax), 13, Ui.TEXT, true));
            float[] hourly = s.today == null ? new float[24] : HealthPage.hourlyAverage(s.today.get(Sample.PRESSURE));
            emoCard.addView(MiniChartView.bars(this, hourly, Ui.CHART_PRESSURE, "压力", "", 100, "今日暂无压力记录"), -1, ui.dp(70));
            ui.gap(emoCard, 4);
        }
        emoCard.addView(ui.text(e.hasData ? e.basis : "今日暂无本地健康数据", 10, Ui.TEXT3, false));
        ui.gap(emoCard, 2);
        emoCard.addView(ui.text(e.note, 10, Ui.TEXT3, false));
        content.addView(emoCard);
        ui.gap(content, 10);

        // ---- 脚注 ----
        content.addView(ui.text("评分与情绪均由本机数据确定性计算，不调用网络；基线与权重见右上角说明。仅用于观察个人趋势，非医疗器械，不作为医疗诊断依据。",
                11, Ui.TEXT3, false));
        ui.gap(content, 20);

        // 关注时刻 → 定位游标
        if (focusMinute >= 0) {
            int m = Math.max(0, Math.min(1439, focusMinute));
            ribbon.setCursorMinute(m);
            snapTime.setText("此刻快照 · " + ScrubData.fmtTime(m));
            snapText.setText(ribbon.snapshot(m));
        }
    }

    private void section(String title) {
        content.addView(ui.text(title, 15, Ui.TEXT2, true));
        ui.gap(content, 8);
    }

    private TextView tag(String text, int color) {
        TextView t = ui.text(text, 10, color, true);
        t.setBackground(ui.shape(MonetPalette.alpha(color, Ui.DARK ? 0.22f : 0.12f), 8));
        ui.pad(t, 6, 2);
        return t;
    }

    private View factorRow(TodayScore.Factor f) {
        LinearLayout row = ui.col();
        row.setBackground(ui.shape(Ui.CARD, Ui.APPLE ? 22 : 26));
        ui.pad(row, 16, 14);
        LinearLayout head = ui.row();
        head.addView(new GlyphView(this, iconOf(f.id), f.available ? colorOf(f.id) : Ui.TEXT3, 15));
        ui.gap(head, 6);
        head.addView(ui.text(f.label, 14, f.available ? Ui.TEXT : Ui.TEXT3, true));
        ui.flex(head, new View(this));
        head.addView(ui.text("权重 " + Math.round(f.weight * 100) + "%", 11, Ui.TEXT3, false));
        ui.gap(head, 8);
        head.addView(ui.text(f.available ? f.score + " 分" : "—", f.available ? 18 : 14,
                f.available ? Ui.TEXT : Ui.TEXT3, true));
        row.addView(head);
        ui.gap(row, 4);
        LinearLayout meta = ui.row();
        meta.addView(ui.text("原始 " + f.raw + " · 基线 " + f.baseline, 12, Ui.TEXT2, false));
        ui.flex(meta, new View(this));
        meta.addView(ui.text(f.status, 12, f.available ? statusColor(f.status) : Ui.TEXT3, true));
        row.addView(meta);
        ui.gap(row, 2);
        row.addView(ui.text(f.note, 10, Ui.TEXT3, false));
        row.setContentDescription(f.label + (f.available ? " " + f.score + " 分，" + f.status : " " + f.status + "，" + f.note));
        return row;
    }

    private int statusColor(String status) {
        if (status.contains("偏高") || status.contains("高于") || status.contains("不足")) return Ui.WARNING;
        if (status.contains("低于基线") && status.contains("心率")) return Ui.SUCCESS;
        if (status.contains("达标") || status.contains("充足") || status.contains("稳定") || status.contains("接近")) return Ui.SUCCESS;
        return Ui.TEXT2;
    }

    private static String iconOf(String id) {
        switch (id) {
            case "hrv": return "pulse";
            case "rhr": return "heart";
            case "sleep": return "moon";
            case "activity": return "steps";
            case "stress": return "gauge";
            default: return "heart";
        }
    }

    private int colorOf(String id) {
        switch (id) {
            case "hrv": return Ui.CHART_HRV;
            case "rhr": return Ui.CHART_HEART;
            case "sleep": return Ui.SLEEP_REM;
            case "activity": return Ui.RING_STEPS;
            case "stress": return Ui.CHART_PRESSURE;
            default: return Ui.PRIMARY;
        }
    }

    private int momentColor(int level) {
        switch (level) {
            case TodayMoments.ALERT: return Ui.DANGER;
            case TodayMoments.WARN: return Ui.WARNING;
            case TodayMoments.INFO: return Ui.INFO;
            default: return Ui.SUCCESS;
        }
    }

    /** 仅用于调试/无障碍：当前展示的日期文本。 */
    String dateLabel() {
        return date.equals(LocalDate.now()) ? "今天" : date.format(DateTimeFormatter.ofPattern("M月d日", Locale.CHINA));
    }
}