package io.github.xleaptic;

import android.Manifest;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

import org.json.JSONObject;

import io.github.xleaptic.ble.RingClient;

/**
 * 我的 tab: ring card + connection/scan (moved from the old device page), sync status with
 * 立即同步 / 补拉最近 7 天, background auto-sync entry, data & export (Health Connect write,
 * Intervals.icu upload), ring tools, permissions entry (OtherSettingsActivity), privacy & version.
 */
final class MyPage implements MainTab {
    private static final int BLE_PERMISSION = 10, ENABLE_BT = 11, HEALTH_PERMISSION = 12, LOCATION_SETTINGS = 13;
    private static final Comparator<RingClient.Discovery> DISCOVERY_ORDER = Comparator
            .comparing((RingClient.Discovery d) -> !d.connectable)
            .thenComparing(d -> d.match).thenComparing(d -> d.source);

    private final MainActivity host;
    private final Ui ui;
    private final RingSession session;
    private final RingClient client;
    private final SyncRuntime runtime;
    private final ExecutorService storage, network;
    private final SharedPreferences prefs;
    private final PcRelayDialog relayDialog;
    private final LinearLayout root;
    private final Map<String, RingClient.Discovery> found = new LinkedHashMap<>();

    private LinearLayout discoveries;
    private View exportAnchor;
    private TextView syncLine, syncDetail, lastSyncText, relayStatusText;
    private Button syncNowButton, backfillButton;
    private boolean showOtherDevices, visible, closed, uploading, awaitingBluetoothResult;
    private String pendingAddress;
    private LocalDate pendingHealth;
    private String pendingHealthRing;

    MyPage(MainActivity host, Ui ui, RingSession session) {
        this.host = host;
        this.ui = ui;
        this.session = session;
        this.client = session.client;
        runtime = SyncRuntime.get(host);
        storage = runtime.storage;
        network = runtime.network;
        prefs = host.getSharedPreferences("device", android.content.Context.MODE_PRIVATE);
        relayDialog = new PcRelayDialog(host, ui, session);
        root = ui.col();
        ui.pad(root, 16, 6);
    }

    @Override public View view() { return root; }

    @Override public void onShown() {
        if (closed || visible) return;
        visible = true;
        render();
    }

    @Override public void onHidden() {
        visible = false;
    }

    void close() {
        closed = true;
        visible = false;
        relayDialog.close();
    }

    // ---- callbacks from MainActivity / RingSession ----

    void onRingChanged() {
        if (!closed && visible) render();
    }

    /** SyncEngine listener: cheap refresh of the sync section without rebuilding the page. */
    void refreshSync() {
        if (closed) return;
        SyncEngine engine = session.syncEngine();
        String address = session.address();
        boolean hasRing = address != null && !address.isEmpty();
        if (syncLine != null) syncLine.setText(engine.statusLine());
        if (syncDetail != null) syncDetail.setText(engine.statusDetail());
        if (lastSyncText != null) {
            long last = hasRing ? Math.max(engine.lastAutoSync(address), engine.lastFullSync(address)) : 0;
            lastSyncText.setText(last == 0 ? "尚无同步记录" : "上次同步  " + SyncEngine.stamp(last));
        }
        boolean ready = session.state() == RingClient.State.READY;
        boolean idle = !engine.syncing();
        if (syncNowButton != null) {
            ui.enable(syncNowButton, ready && idle);
            syncNowButton.setText(idle ? "立即同步" : "同步中…");
        }
        if (backfillButton != null) ui.enable(backfillButton, ready && idle);
    }

    void updateRelayStatus() {
        if (closed) return;
        if (relayStatusText != null) relayStatusText.setText(session.relayStatus());
        else if (visible && session.forwardsToPc()) render();
    }

    boolean isVisible() { return visible; }

    /** Scrolls the My tab's scroll container so that the 数据与导出 section is visible. */
    void scrollToDataExport() {
        final View anchor = exportAnchor;
        if (anchor == null) return;
        final View scroll = (View) root.getParent();
        if (!(scroll instanceof ScrollView)) return;
        scroll.post(() -> ((ScrollView) scroll).scrollTo(0, anchor.getTop()));
    }

    boolean isAwaitingBluetoothResult() { return awaitingBluetoothResult; }

    /** Connects to a saved ring (called from MainActivity.onStart). */
    void reconnect(String mac) { connectTo(mac); }

    void saveState(android.os.Bundle out) {
        out.putBoolean("awaitingBluetoothResult", awaitingBluetoothResult);
        if (awaitingBluetoothResult) out.putString("pendingAddress", pendingAddress);
    }

    void restoreState(android.os.Bundle saved) {
        if (saved == null) return;
        awaitingBluetoothResult = saved.getBoolean("awaitingBluetoothResult");
        pendingAddress = saved.getString("pendingAddress");
    }

    // ---- rendering ----

    void render() {
        if (closed) return;
        String address = session.address();
        RingClient.State state = session.state();
        boolean paused = session.paused();
        root.removeAllViews();
        discoveries = null;
        exportAnchor = null;
        syncLine = syncDetail = lastSyncText = relayStatusText = null;
        syncNowButton = backfillButton = null;

        if (true) {
            renderCompactRingHeader(address, state, paused);
        } else {
        LinearLayout card = ui.col();
        ui.pad(card, 18, 17);
        card.setBackground(ui.shape(Ui.PRIMARY_CONTAINER, 18));
        String name = session.deviceName();
        card.addView(ui.text(name.isEmpty() ? "戒指" : name, 23, Ui.ON_PRIMARY_CONTAINER, true));
        ui.gap(card, 5);
        card.addView(ui.text(session.detail(), 15, Ui.ON_PRIMARY_CONTAINER, false));
        if (paused) {
            card.addView(ui.text("已暂停自动重连。请在另一台设备上连接戒指。如果手机上还有其他应用连着戒指，请先在该应用中断开。",
                    14, Ui.ON_PRIMARY_CONTAINER, false));
        }
        if (address != null && !address.isEmpty()) {
            ui.gap(card, 5);
            card.addView(ui.text(address + (session.battery() >= 0 ? "   ·   电量 " + session.battery() + "%" : ""),
                    13, Ui.ON_PRIMARY_CONTAINER_2, false));
        }
        root.addView(card);
        ui.gap(root, 10);
        }

        // T48: 扫描列表由 renderCompactRingHeader 在扫描态放入设备卡片内部（按 Lux 三状态预览）。

        loadTodayLog();
        renderBaselineCard();

        sectionHead(root, "同步与监测", null);
        LinearLayout syncCard = listCard();
        String syncState = runtime.settings.collects(address) ? "已开启" : "已关闭";
        syncCard.addView(setRow("后台同步设置", "手动测量与日志 · 后台每小时同步", syncState,
                () -> AutoSyncDialog.show(host, ui, runtime, address, this::render, syncExtras())));
        syncCard.addView(setRow("定时关闭同步", "夜间省电 · 停同步与手势长连 · 充电时可关", "",
                () -> host.startActivity(new Intent(host, SyncScheduleActivity.class))));
        exportAnchor = syncCard;
        boolean ready = state == RingClient.State.READY;
        syncCard.addView(setRow("监测项目", "心率、血氧、体温、HRV、压力、睡眠", "",
                ready ? this::monitorSettings : () -> host.toast("请先连接戒指")));
        syncCard.addView(setRow("身体参数", bodySummary(), "", this::bodyAndCycleDialog));
        root.addView(syncCard);

        sectionHead(root, "手势与保活", null);
        LinearLayout keepCard = listCard();
        keepCard.addView(setRow("权限与保活", "左文右状态 · 守护默认开", "",
                () -> host.startActivity(new Intent(host, OtherSettingsActivity.class))));
        keepCard.addView(setRow("来电与消息提醒", "来电振动 · 短信与社交通知推送", "",
                () -> host.startActivity(new Intent(host, ReminderSettingsActivity.class))));
        keepCard.addView(setRow("今日状态评分说明", "查看状态评分的构成", "", this::showStatusScoreNote));
        root.addView(keepCard);

        ui.gap(root, 12);
        TextView note = ui.text("手动测量与日志在「后台同步设置」内", 12, Ui.TEXT2, false);
        note.setGravity(Gravity.CENTER);
        root.addView(note, new LinearLayout.LayoutParams(-1, -2));

        // 预览我的页没有外观入口；外观、自定义背景和卡片模糊滑杆仍从这里进入。
        sectionHead(root, "外观", null);
        LinearLayout lookCard = listCard();
        AppTheme currentTheme = ThemeEngine.current(host);
        String lookSub = (currentTheme.apple ? "Apple 风格" : "Miuix 风格") + " · "
                + (AppTheme.MODE_SYSTEM.equals(currentTheme.mode) ? "跟随系统" : currentTheme.dark ? "深色" : "浅色")
                + " · " + currentTheme.paletteLabel;
        lookCard.addView(setRow("外观（风格 / 深浅 / 取色）", lookSub, "",
                () -> host.startActivity(new Intent(host, AppearanceActivity.class))));
        root.addView(lookCard);

        sectionHead(root, "关于", null);
        LinearLayout aboutCard = listCard();
        aboutCard.addView(setRow("隐私说明", "版本  " + versionLabel(), "", this::showPrivacy));
        root.addView(aboutCard);
        ui.gap(root, 18);
    }

    private void sectionHead(LinearLayout parent, String title, String more) {
        ui.gap(parent, 18);
        LinearLayout row = ui.row();
        ui.flex(row, ui.text(title, 17, Ui.TEXT2, true));
        if (more != null) row.addView(ui.text(more, 12, Ui.TEXT3, false));
        parent.addView(row);
        ui.gap(parent, 8);
    }

    private LinearLayout listCard() {
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(card, 6, 4);
        return card;
    }

    private View setRow(String title, String sub, String right, Runnable action) {
        LinearLayout row = ui.row();
        ui.pad(row, 10, 12);
        LinearLayout main = ui.col();
        main.addView(ui.text(title, 15, Ui.TEXT, true));
        if (sub != null && !sub.isEmpty()) {
            ui.gap(main, 2);
            main.addView(ui.text(sub, 12, Ui.TEXT2, false));
        }
        ui.flex(row, main);
        if (right != null && !right.isEmpty()) {
            row.addView(ui.text(right, 13, Ui.TEXT2, false));
            ui.gap(row, 6);
        }
        row.addView(ui.text("›", 20, Ui.TEXT3, false));
        row.setOnClickListener(v -> action.run());
        return row;
    }

    private String bodySummary() {
        String sex = UserProfile.sex(host);
        String sexText = UserProfile.SEX_MALE.equals(sex) ? "男性" : UserProfile.SEX_FEMALE.equals(sex) ? "女性" : "性别未填";
        String ageText = UserProfile.age(host) <= 0 ? "年龄未填" : UserProfile.age(host) + " 岁";
        return sexText + " · " + ageText + " · 身高 " + Math.round(UserProfile.heightCm(host)) + " cm · 体重 "
                + Math.round(UserProfile.weightKg(host)) + " kg · BMI " + HealthReferences.bmiText(host) + " " + HealthReferences.bmiCat(host);
    }


    private DayLog todayLog;
    private String todayLogRing = "";
    private boolean todayLogLoading;
    private boolean todayLogLoaded;

    private void loadTodayLog() {
        String ring = session.address();
        final String key = ring == null ? "" : ring;
        if (todayLogLoading) return;
        if (todayLogLoaded && key.equals(todayLogRing)) return;
        todayLogLoading = true;
        storage.execute(() -> {
            DayLog loaded = null;
            try { if (!key.isEmpty()) loaded = runtime.db.read(key, java.time.LocalDate.now()); }
            catch (RuntimeException ignored) { loaded = null; }
            final DayLog result = loaded;
            host.runOnUiThread(() -> {
                todayLogLoading = false;
                if (closed) return;
                todayLog = result;
                todayLogRing = key;
                todayLogLoaded = true;
                if (visible) render();
            });
        });
    }

    private Double todayValue(String id) {
        if (todayLog == null) return null;
        if (HealthMetrics.HEART_RATE.equals(id)) return TodayScore.restingHeartRate(todayLog);
        Double value = HealthInsight.dailyValue(todayLog, id);
        if (HealthMetrics.SLEEP.equals(id) && value != null) return value / 60.0;
        return value;
    }

    private String formatMeasured(String id, Double value) {
        if (value == null) return "--";
        if (HealthMetrics.SLEEP.equals(id)) return String.format(java.util.Locale.ROOT, "%.1f 小时", value);
        if (HealthMetrics.TEMPERATURE.equals(id)) return String.format(java.util.Locale.ROOT, "%.1f°C", value);
        if (HealthMetrics.SPO2.equals(id)) return String.format(java.util.Locale.ROOT, "%.1f%%", value);
        if (HealthMetrics.HRV.equals(id)) return Math.round(value) + " ms";
        return Math.round(value) + " bpm";
    }

    private int statusColor(String state) {
        if (state == null) return Ui.TEXT2;
        if (state.contains("高于") || state.contains("低于") || state.contains("超出")) return Ui.WARNING;
        if (state.contains("参考区内") || "正常".equals(state)) return Ui.SUCCESS;
        return Ui.TEXT3;
    }

    private void renderBaselineCard() {
        sectionHead(root, "健康基线", "按身体参数匹配");
        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(card, 14, 12);
        LinearLayout head = ui.row();
        String title = HealthReferences.matched(host) ? HealthReferences.profileLabel(host) + "健康参考" : "健康参考";
        ui.flex(head, ui.text(title, 16, Ui.TEXT, true));
        Button edit = ui.pill("修改参数", Ui.CARD2, Ui.TEXT, this::bodyAndCycleDialog);
        head.addView(edit);
        card.addView(head);
        ui.gap(card, 6);
        String sex = UserProfile.sex(host);
        String sexText = UserProfile.SEX_MALE.equals(sex) ? "男" : UserProfile.SEX_FEMALE.equals(sex) ? "女" : "未填";
        String ageText = UserProfile.age(host) <= 0 ? "未填" : String.valueOf(UserProfile.age(host));
        card.addView(ui.text("身高 " + Math.round(UserProfile.heightCm(host)) + " cm · 体重 " + Math.round(UserProfile.weightKg(host))
                + " kg · " + ageText + " 岁 · " + sexText + "性 → BMI " + HealthReferences.bmiText(host) + "（" + HealthReferences.bmiCat(host)
                + "）· 健康体重 " + HealthReferences.healthyWeightText(host) + " · 基础代谢约 " + HealthReferences.bmrText(host), 12, Ui.TEXT2, false));
        String[] ids = {HealthMetrics.SLEEP, HealthMetrics.HEART_RATE, HealthMetrics.HRV, HealthMetrics.SPO2, HealthMetrics.TEMPERATURE};
        String[] names = {"睡眠推荐", "静息心率", "HRV", "血氧", "体温"};
        for (int i = 0; i < ids.length; i++) {
            HealthReferences.Band band = HealthReferences.band(host, ids[i]);
            Double measured = todayValue(ids[i]);
            String cur = formatMeasured(ids[i], measured);
            String state = measured == null ? "无数据" : (band == null ? "未匹配" : HealthReferences.status(measured, band));
            baselineRow(card, names[i], band == null ? "未匹配" : band.text, cur, state, statusColor(state));
        }
        String weightState = HealthReferences.matched(host) ? HealthReferences.bmiCat(host) : "未匹配";
        baselineRow(card, "体重", HealthReferences.healthyWeightText(host), Math.round(UserProfile.weightKg(host)) + " kg",
                weightState, "正常".equals(weightState) ? Ui.SUCCESS : Ui.WARNING);
        ui.gap(card, 8);
        card.addView(ui.text("依据：中国成人 BMI 标准（WS/T 428-2013）、NSF/AASM 睡眠时长、AHA 静息心率与 HRV 年龄常模、Mifflin-St Jeor 基础代谢公式。压力为戒指分级分，无统一医学基线。修改性别/年龄/身高/体重后自动重新匹配，首页与详情参考区同步更新。仅供健康参考，非医疗诊断。", 12, Ui.TEXT3, false));
        root.addView(card);
    }

    private void baselineRow(LinearLayout card, String name, String ref, String cur, String state, int stateColor) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 8);
        ui.flex(row, ui.text(name, 13, Ui.TEXT, false));
        row.addView(ui.text(ref, 13, Ui.TEXT2, false));
        ui.gap(row, 8);
        row.addView(ui.text(cur, 13, Ui.TEXT, true));
        if (state != null && !state.isEmpty()) {
            ui.gap(row, 8);
            row.addView(ui.text(state, 12, stateColor, true));
        }
        card.addView(row);
    }

    private void showStatusScoreNote() {
        Ui.dialog(host).setTitle("今日状态评分说明")
                .setMessage("状态评分由睡眠、恢复（HRV）等当日数据构成，具体分数在健康页展示。这里不使用预览中的示例分数。仅供健康参考，非医疗诊断。")
                .setPositiveButton("关闭", null)
                .show();
    }


    /** 预览我的页不再单独列出的原有操作，收进后台同步设置，避免入口丢失。 */
    private LinearLayout syncExtras() {
        LinearLayout box = ui.col();
        box.addView(ui.text("其他操作", 15, Ui.TEXT, true));
        ui.gap(box, 6);
        String address = session.address();
        RingClient.State state = session.state();
        boolean ready = state == RingClient.State.READY;
        boolean hasRing = address != null && !address.isEmpty();
        box.addView(ui.button("扫描附近戒指", false, () -> beginBluetooth(null)));
        ui.gap(box, 6);
        if (state != RingClient.State.IDLE && state != RingClient.State.SCANNING) {
            String label = state == RingClient.State.CONNECTING ? "取消连接"
                    : state == RingClient.State.SYNCING ? "中止操作并断开戒指" : "断开戒指连接";
            box.addView(ui.button(label, false, session::disconnectByUser));
            ui.gap(box, 6);
        }
        box.addView(ui.button("补拉最近 7 天", false, this::backfill));
        ui.gap(box, 6);
        box.addView(ui.button("同步诊断（上次同步）", false, this::showSyncDiagnostics));
        ui.gap(box, 6);
        box.addView(ui.button("写入 Health Connect（当天）", false, this::health));
        ui.gap(box, 6);
        box.addView(ui.button("上传当天汇总（Intervals.icu / API key）", false, this::intervals));
        ui.gap(box, 6);
        box.addView(ui.button("让戒指震动", false, this::vibrate));
        ui.gap(box, 6);
        box.addView(ui.button("管理闹钟", false, this::alarms));
        ui.gap(box, 6);
        box.addView(ui.button("转发手势到电脑", false, () -> relayDialog.show(prefs.getString("pc_relay_host", ""))));
        if (!ready) { /* 原按钮的可用状态由各操作内部提示，这里不改协议。 */ }
        if (!hasRing) { }
        return box;
    }

    private void action(String name, boolean enabled, boolean primary, Runnable action) {
        Button b = ui.button(name, primary, action);
        ui.enable(b, enabled);
        root.addView(b);
        ui.gap(root, 6);
    }

    /** 身体参数与周期（本地手动录入）：身高/体重用于里程热量估算；周期为本地记录，不推测。 */
    private void bodyAndCycleDialog() {
        LinearLayout box = ui.col();
        ui.pad(box, 20, 8);
        EditText h = FormUi.input(host, ui, "默认 170",
                String.valueOf(Math.round(UserProfile.heightCm(host))),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText w = FormUi.input(host, ui, "默认 65",
                String.valueOf(Math.round(UserProfile.weightKg(host))),
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        EditText len = FormUi.input(host, ui, "18–45，默认 28",
                String.valueOf(CycleTracker.length(host)), InputType.TYPE_CLASS_NUMBER);
        FormUi.addField(box, ui, "身高（cm）", h);
        ui.gap(box, 12);
        FormUi.addField(box, ui, "体重（kg）", w);
        ui.gap(box, 12);
        FormUi.addField(box, ui, "周期长度（天）", len);
        ui.gap(box, 12);
        EditText ageField = FormUi.input(host, ui, "未填写",
                UserProfile.age(host) <= 0 ? "" : String.valueOf(UserProfile.age(host)), InputType.TYPE_CLASS_NUMBER);
        FormUi.addField(box, ui, "年龄（岁）", ageField);
        ui.gap(box, 8);
        final String[] sexChoice = { UserProfile.sex(host) };
        LinearLayout sexRow = ui.row();
        Button male = ui.button("男", false, () -> {});
        Button female = ui.button("女", false, () -> {});
        Runnable paintSex = () -> {
            paintSexChoice(male, UserProfile.SEX_MALE.equals(sexChoice[0]));
            paintSexChoice(female, UserProfile.SEX_FEMALE.equals(sexChoice[0]));
        };
        male.setOnClickListener(v -> { sexChoice[0] = UserProfile.SEX_MALE; paintSex.run(); });
        female.setOnClickListener(v -> { sexChoice[0] = UserProfile.SEX_FEMALE; paintSex.run(); });
        paintSex.run();
        ui.flex(sexRow, male);
        ui.gap(sexRow, 8);
        ui.flex(sexRow, female);
        box.addView(ui.text("性别", 13, Ui.TEXT2, true));
        ui.gap(box, 4);
        box.addView(sexRow);
        ui.gap(box, 4);
        box.addView(ui.text("年龄和性别只保存在本机，用于匹配已提供的参考区间。参考区间按预览中的年龄和性别表匹配。", 12, Ui.TEXT2, false));
        ui.gap(box, 12);
        android.widget.TextView cycleInfo = ui.text(CycleTracker.lastStart(host) == null
                ? "周期：未录入（空态，不推测）"
                : "周期：上次经期开始 " + CycleTracker.lastStart(host) + " · 长度 " + CycleTracker.length(host) + " 天", 12, Ui.TEXT2, false);
        box.addView(cycleInfo);
        ui.gap(box, 6);

        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        Runnable refreshInfo = () -> cycleInfo.setText(CycleTracker.lastStart(host) == null
                ? "周期：未录入（空态，不推测）"
                : "周期：上次经期开始 " + CycleTracker.lastStart(host) + " · 长度 " + CycleTracker.length(host) + " 天");

        Button startToday = ui.button("把今天设为经期开始日", false, () -> {
            int l = parseOr(len.getText().toString(), CycleTracker.length(host));
            CycleTracker.set(host, java.time.LocalDate.now(), l);
            refreshInfo.run();
            render();
        });
        Button clear = ui.button("清除周期记录", false, () -> {
            CycleTracker.clear(host);
            refreshInfo.run();
            render();
        });
        box.addView(startToday);
        ui.gap(box, 6);
        box.addView(clear);

        android.app.AlertDialog dialog = Ui.dialog(host).setTitle("身体参数与周期")
                .setView(box)
                .setPositiveButton("保存", (d, which) -> {
                    double hh = parseDouble(h.getText().toString(), UserProfile.heightCm(host));
                    double ww = parseDouble(w.getText().toString(), UserProfile.weightKg(host));
                    UserProfile.set(host, hh, ww);
                    int ageValue = 0; try { ageValue = Integer.parseInt(ageField.getText().toString().trim()); } catch (RuntimeException ignored) { ageValue = 0; }
                    UserProfile.setDemographics(host, ageValue, sexChoice[0]);
                    int l = parseOr(len.getText().toString(), CycleTracker.length(host));
                    if (CycleTracker.lastStart(host) != null) CycleTracker.set(host, CycleTracker.lastStart(host), l);
                    else if (l != CycleTracker.length(host)) host.getSharedPreferences("cycle", android.content.Context.MODE_PRIVATE).edit().putInt("length_days", Math.max(18, Math.min(45, l))).apply();
                    android.widget.Toast.makeText(host, "已保存（仅保存在本机）", android.widget.Toast.LENGTH_SHORT).show();
                    render();
                })
                .setNegativeButton("取消", null)
                .create();
        holder[0] = dialog;
        dialog.show();
    }

    private static double parseDouble(String s, double fallback) {
        try { double v = Double.parseDouble(s.trim()); return Double.isNaN(v) || v <= 0 ? fallback : v; }
        catch (RuntimeException e) { return fallback; }
    }

    private static int parseOr(String s, int fallback) {
        try { int v = Integer.parseInt(s.trim()); return v < 18 || v > 45 ? fallback : v; }
        catch (RuntimeException e) { return fallback; }
    }

    private void backgroundStatus(String label, int target) {
        SyncSettings settings = runtime.settings;
        String address = session.address();
        long at = settings.statusTime(address, target);
        String stamp = at == 0 ? "" : " · " + Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
        String detail = settings.status(address, target);
        if (target == RingStore.INTERVALS && settings.rejectedKey(address)) detail = "API key 被拒绝，请重新填写";
        root.addView(ui.text(label + "  " + detail + stamp, 14, Ui.TEXT2, false));
    }

    // ---- sync actions ----

    private void syncNow() {
        String address = session.address();
        SyncEngine engine = session.syncEngine();
        if (engine.syncing()) {
            host.toast("正在同步…");
            return;
        }
        if (session.state() != RingClient.State.READY) {
            host.toast("请先连接戒指");
            return;
        }
        engine.manualSync(address);
    }

    private void backfill() {
        String address = session.address();
        SyncEngine engine = session.syncEngine();
        if (session.state() != RingClient.State.READY) {
            host.toast("请先连接戒指");
            return;
        }
        engine.backfill(address);
    }

    // ---- ring tools ----

    /** 同步诊断（v0.6.1）：展示上次同步每个请求的 收帧/解码/入库/状态与失败原因。 */
    private void showSyncDiagnostics() {
        String address = session.address();
        String text = address == null || address.isEmpty() ? ""
                : host.getSharedPreferences("sync_state", android.content.Context.MODE_PRIVATE).getString("report." + address, "");
        if (text == null || text.isEmpty()) text = "尚无诊断记录：请先连接戒指并同步一次（连接后会自动同步）。";
        Ui.dialog(host).setTitle("同步诊断（上次同步）").setMessage(text).setPositiveButton("知道了", null).show();
    }

    /** 手动测量日志：只读展示 manual_measure_log 已保存的原文（含原始帧），并可复制全部发给分析。 */
    private void showManualMeasureLog() {
        String stored = ManualMeasureLog.entries(host);
        boolean empty = stored == null || stored.isEmpty();
        String shown = empty ? "尚无手动测量日志。" : stored;
        TextView view = ui.text(shown, 12, Ui.TEXT, false);
        view.setTextIsSelectable(true);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        ScrollView scroll = new ScrollView(host);
        int pad = ui.dp(20);
        scroll.setPadding(pad, ui.dp(8), pad, ui.dp(8));
        scroll.addView(view);
        AlertDialog.Builder builder = Ui.dialog(host)
                .setTitle("手动测量日志")
                .setView(scroll)
                .setPositiveButton("关闭", null);
        if (!empty) {
            final String copyText = stored;
            builder.setNeutralButton("复制全部", (dialog, which) -> {
                ClipboardManager clipboard = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("manual_measure_log", copyText));
                    Toast.makeText(host, "已复制全部手动测量日志", Toast.LENGTH_SHORT).show();
                }
            });
        }
        builder.show();
    }

    private void monitorSettings() {
        session.prepareForUserAction();
        io.github.xleaptic.ble.MonitoringDialog.show(host, client);
    }

    private void vibrate() {
        session.prepareForUserAction();
        client.findRing();
    }

    private void alarms() {
        session.prepareForUserAction();
        io.github.xleaptic.ble.DeviceDialogs.alarms(host, client, session.address());
    }

    // ---- discovery / BLE ----

    private void renderDevices() {
        if (discoveries == null) return;
        discoveries.removeAllViews();
        if (found.isEmpty()) {
            showOtherDevices = false;
            return;
        }
        List<RingClient.Discovery> devices = new ArrayList<>(found.values());
        devices.sort(DISCOVERY_ORDER);
        int others = 0;
        for (RingClient.Discovery device : devices) {
            if (device.match == RingClient.Match.UNKNOWN) others++;
            else showDiscovery(device);
        }
        if (others == 0) return;
        Button toggle = ui.button((showOtherDevices ? "收起" : "展开") + "其他蓝牙设备 (" + others + ")",
                false, () -> {
                    showOtherDevices = !showOtherDevices;
                    renderDevices();
                });
        discoveries.addView(toggle);
        if (showOtherDevices) {
            ui.gap(discoveries, 6);
            for (RingClient.Discovery device : devices) {
                if (device.match == RingClient.Match.UNKNOWN) showDiscovery(device);
            }
        }
    }

    private String discoveryLabel(RingClient.Discovery device) {
        String title;
        switch (device.match) {
            case LAST_USED: title = "上次使用的戒指"; break;
            case COMMAND_SERVICE: title = "匹配戒指服务"; break;
            case NAME: title = "疑似戒指"; break;
            default: title = device.name.isEmpty() ? "未命名设备" : device.name;
        }
        String deviceName = session.deviceName();
        String name = device.name.isEmpty() && device.match == RingClient.Match.LAST_USED ? deviceName : device.name;
        if (device.match != RingClient.Match.UNKNOWN && !name.isEmpty()) title += " · " + name;
        String detail;
        switch (device.source) {
            case CONNECTED: detail = "系统已连接"; break;
            case BONDED: detail = "已配对"; break;
            default: detail = device.rssi + " dBm";
        }
        if (!device.connectable) detail += " · 广播不可连接";
        return title + "\n" + device.address + " · " + detail;
    }

    private void showDiscovery(RingClient.Discovery device) {
        Button row = ui.button(discoveryLabel(device), device.connectable && device.match != RingClient.Match.UNKNOWN,
                () -> beginBluetooth(device.address));
        ui.enable(row, device.connectable);
        row.setTag(device.address);
        row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = ui.dp(6);
        discoveries.addView(row, params);
    }

    void onDevice(RingClient.Discovery device) {
        RingClient.Discovery previous = found.get(device.address);
        if (previous != null) device = previous.merge(device);
        found.put(device.address, device);
        if (discoveries == null) return;
        if (previous == null || DISCOVERY_ORDER.compare(previous, device) != 0) {
            renderDevices();
        } else {
            Button row = discoveries.findViewWithTag(device.address);
            if (row != null) {
                String label = discoveryLabel(device);
                if (!label.contentEquals(row.getText())) row.setText(label);
            }
        }
    }

    private String[] blePermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return pendingAddress != null
                    ? new String[]{Manifest.permission.BLUETOOTH_CONNECT}
                    : new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return pendingAddress == null && locationAvailable()
                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION} : new String[0];
    }

    private void beginBluetooth(String mac) {
        pendingAddress = mac;
        for (String permission : blePermissions()) {
            if (host.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                host.requestPermissions(blePermissions(), BLE_PERMISSION);
                awaitingBluetoothResult = true;
                return;
            }
        }
        continueBluetooth();
    }

    private void connectTo(String mac) {
        pendingAddress = mac;
        // T48: 手动从扫描列表发起连接前清除手动断开的暂停标记，否则 paused 会残留导致手势保活/后台同步失效。
        RingHandoff.resume(host, mac);
        RingClient.Discovery device = found.get(mac);
        String connectingName = mac.equals(session.address()) ? session.deviceName() : "";
        if (device != null && !device.name.isEmpty()) connectingName = device.name;
        session.connect(mac, connectingName);
    }

    private void continueBluetooth() {
        BluetoothManager bt = host.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bt == null ? null : bt.getAdapter();
        if (adapter == null) {
            host.toast("此设备没有蓝牙适配器");
            return;
        }
        try {
            if (!adapter.isEnabled()) {
                host.startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ENABLE_BT);
                awaitingBluetoothResult = true;
                return;
            }
            if (pendingAddress == null) {
                boolean locationOff = Build.VERSION.SDK_INT <= 30 && !locationAvailable();
                boolean scanNearby = Build.VERSION.SDK_INT >= 31 || !locationOff
                        && host.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                found.clear();
                renderDevices();
                session.scan(scanNearby);
                if (locationOff) {
                    Ui.dialog(host).setMessage("已检查系统已知戒指。打开定位可继续扫描新的附近设备。")
                            .setNegativeButton("返回设备列表", null).setPositiveButton("打开定位设置", (d, w) -> {
                                host.startActivityForResult(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), LOCATION_SETTINGS);
                                awaitingBluetoothResult = true;
                            }).show();
                }
            } else {
                RingHandoff.resume(host, pendingAddress);
                connectTo(pendingAddress);
            }
        } catch (SecurityException e) {
            toastError("蓝牙权限已撤销", e);
        } catch (RuntimeException e) {
            toastError("无法使用蓝牙", e);
        }
    }

    private boolean locationAvailable() {
        LocationManager lm = host.getSystemService(LocationManager.class);
        if (lm == null) return false;
        if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        return Settings.Secure.getInt(host.getContentResolver(), Settings.Secure.LOCATION_MODE, 0)
                != Settings.Secure.LOCATION_MODE_OFF;
    }

    /** Returns true when the result was consumed by this page. */
    boolean onActivityResult(int request, int result, Intent data) {
        if (request != ENABLE_BT && request != LOCATION_SETTINGS) return false;
        if (request == ENABLE_BT || request == LOCATION_SETTINGS) awaitingBluetoothResult = false;
        if (request == ENABLE_BT && result == android.app.Activity.RESULT_OK
                || request == LOCATION_SETTINGS && locationAvailable()) {
            beginBluetooth(pendingAddress);
        }
        return true;
    }

    /** Returns true when the permission result was consumed by this page. */
    boolean onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        if (request == PcRelayDialog.NETWORK_PERMISSION) {
            relayDialog.onPermissionResult(grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED);
            return true;
        }
        if (request == BLE_PERMISSION) {
            awaitingBluetoothResult = false;
            for (String p : blePermissions()) {
                if (host.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                    if (Build.VERSION.SDK_INT <= 30 && pendingAddress == null) {
                        continueBluetooth();
                        host.toast("定位权限未开启，仅显示系统已知戒指");
                        return true;
                    }
                    host.toast("扫描和连接需要蓝牙权限。可在系统的应用权限中开启。");
                    return true;
                }
            }
            continueBluetooth();
            return true;
        }
        if (request == HEALTH_PERMISSION) {
            if (Build.VERSION.SDK_INT >= 34 && pendingHealth != null) writeHealth();
            return true;
        }
        if (request == AutoSyncDialog.HEALTH_PERMISSION) {
            if (Build.VERSION.SDK_INT >= 34) {
                for (String permission : HealthExport.permissions(null)) {
                    if (host.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                        runtime.settings.status(session.address(), RingStore.HEALTH, "部分或全部写入权限未获授权");
                        host.toast("Health Connect 只会写入已获授权的类型");
                        break;
                    }
                }
                SyncJobs.requestExports(host, runtime.settings, session.address());
                if (visible) render();
            }
            return true;
        }
        return false;
    }

    // ---- health export & cloud upload ----

    private void health() {
        if (Build.VERSION.SDK_INT < 34) {
            host.toast("系统健康数据写入需要 Android 14 或更高版本。");
            return;
        }
        final String ring = session.address();
        if (ring == null || ring.isEmpty()) {
            host.toast("请先连接戒指");
            return;
        }
        storage.execute(() -> {
            try {
                DayLog day = runtime.db.read(ring, LocalDate.now());
                host.runOnUiThread(() -> {
                    if (closed) return;
                    List<String> needed = HealthExport.permissions(day);
                    if (needed.isEmpty()) {
                        host.toast("当天没有可写入的心率、血氧、分段步数或睡眠记录");
                        return;
                    }
                    pendingHealth = day.date;
                    pendingHealthRing = ring;
                    List<String> missing = new ArrayList<>();
                    for (String p : needed) {
                        if (host.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
                    }
                    if (missing.isEmpty()) writeHealth();
                    else host.requestPermissions(missing.toArray(new String[0]), HEALTH_PERMISSION);
                });
            } catch (RuntimeException e) {
                host.runOnUiThread(() -> host.toast("读取当天记录失败 · " + e.getMessage()));
            }
        });
    }

    private void writeHealth() {
        final LocalDate requested = pendingHealth;
        final String ring = pendingHealthRing;
        pendingHealth = null;
        pendingHealthRing = null;
        if (requested == null || ring == null) return;
        runtime.health.execute(() -> {
            try {
                HealthExport.Result result = HealthExport.write(host, ring, runtime.db.read(ring, requested),
                        runtime.db.nextHealthVersion(), 0, () -> true);
                host.runOnUiThread(() -> host.toast(result.message));
            } catch (RuntimeException e) {
                host.runOnUiThread(() -> toastError("无法写入 Health Connect", e));
            }
        });
    }

    private void intervals() {
        if (uploading) {
            host.toast("正在上传");
            return;
        }
        final LocalDate requested = LocalDate.now();
        final String ring = session.address();
        if (ring == null || ring.isEmpty()) {
            host.toast("请先连接戒指");
            return;
        }
        storage.execute(() -> {
            try {
                final JSONObject values = runtime.db.wellness(ring, requested);
                host.runOnUiThread(() -> {
                    if (!closed) promptUpload(ring, requested, values);
                });
            } catch (Exception e) {
                host.runOnUiThread(() -> toastError("生成当天汇总失败", e));
            }
        });
    }

    private void promptUpload(final String ring, final LocalDate date, JSONObject values) {
        if (values.length() == 0) {
            host.toast("当天没有可上传的汇总指标");
            return;
        }
        LinearLayout p = ui.col();
        ui.pad(p, 22, 8);
        List<String> fields = new ArrayList<>();
        if (values.has("steps")) fields.add("步数");
        if (values.has("hrvSDNN")) fields.add("HRV SDNN");
        if (values.has("sleepSecs")) fields.add("睡眠时长");
        if (values.has("avgSleepingHR")) fields.add("睡眠心率");
        p.addView(ui.text("将上传 " + date + " 的可用日汇总（步数、HRV SDNN、睡眠时长、睡眠心率）。当前有 "
                + String.join("、", fields) + "。", 15, Ui.TEXT, false));
        EditText key = new EditText(host);
        key.setSingleLine();
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setHint("API key（仅用于本次上传）");
        key.setSaveEnabled(false);
        key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        p.addView(key);
        AlertDialog d = Ui.dialog(host).setTitle("上传当天汇总").setView(p)
                .setNegativeButton("取消", null).setPositiveButton("上传", null).create();
        d.show();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String secret = key.getText().toString().trim();
            if (secret.isEmpty()) {
                key.setError("请输入 API key");
                return;
            }
            key.setText("");
            d.dismiss();
            uploading = true;
            network.execute(() -> {
                String result;
                try {
                    JSONObject latest = runtime.db.wellness(ring, date);
                    if (latest.length() == 0) result = "当天没有可上传的汇总指标";
                    else {
                        Intervals.upload(latest, secret);
                        result = "已上传 " + date + " 的汇总";
                    }
                } catch (Exception e) {
                    result = "上传失败 · " + e.getMessage();
                }
                final String feedback = result;
                host.runOnUiThread(() -> {
                    uploading = false;
                    host.toast(feedback);
                });
            });
        });
    }

    // ---- privacy & version ----

    private void showPrivacy() {
        String text = "健康数据的使用\n\n戒指记录保存在本机。选择写入 Health Connect 后，"
                + host.getString(R.string.app_name) + " 会把当天获得授权的心率、分段步数、血氧、体温和睡眠分期写入系统健康数据。"
                + "\n\n手动上传 Intervals.icu 时，当天可用的日步数、HRV SDNN、睡眠时长和睡眠心率会发送至该服务。手动输入的 API key 仅用于当次上传。"
                + "\n\n后台采集默认关闭。开启后，应用可定期连接已确认的戒指，并将读取到的记录保存在本机。自动导出须分别开启 Health Connect 或 Intervals.icu。自动上传所用的 Intervals.icu API key 使用 Android Keystore 加密保存在本机，可以随时在后台同步设置中停用上传、替换密钥或忘记密钥。";
        Ui.dialog(host).setTitle("隐私说明").setMessage(text).setPositiveButton("关闭", null).show();
    }

    private String versionLabel() {
        try {
            PackageInfo info = host.getPackageManager().getPackageInfo(host.getPackageName(), 0);
            return info.versionName + "（" + info.getLongVersionCode() + "）";
        } catch (Exception e) {
            return "";
        }
    }

    private void toastError(String msg, Exception e) {
        host.runOnUiThread(() -> host.toast(msg + " · " + e.getMessage()));
    }

    /** T48 按 Lux 三状态预览：已连接（标题行含纯文字「断开」）、未连接（搜寻戒指）、正在扫描（停止扫描+结果+禁用断开）。 */
    private void renderCompactRingHeader(String address, RingClient.State state, boolean paused) {
        boolean hasRing = address != null && !address.isEmpty();
        boolean scanning = state == RingClient.State.SCANNING;
        boolean connecting = state == RingClient.State.CONNECTING;
        boolean searching = scanning || connecting;
        boolean connected = state == RingClient.State.READY || state == RingClient.State.SYNCING;
        // 夜间省电提示保留：触发时在未连接卡显示 INFO 状态与底部说明，不破坏 T21。
        SyncScheduleSettings nightSchedule = new SyncScheduleSettings(host);
        String nightStatus = NightPowerSaving.myPageNightStatus(
                NightPowerSaving.active(nightSchedule, System.currentTimeMillis()),
                connected, searching, nightSchedule.nightEndAxis());
        boolean nightSavingShown = nightStatus != null;
        String status = connected ? "已连接" : searching ? (connecting ? "连接中" : "搜索中") : "未连接";
        int statusColor = connected ? Ui.SUCCESS : searching ? Ui.WARNING : Ui.TEXT2;
        if (nightSavingShown) {
            status = nightStatus;
            statusColor = Ui.INFO;
        }

        LinearLayout card = ui.col();
        card.setBackground(ui.shape(Ui.CARD, ui.APPLE ? 20 : 24));
        ui.pad(card, 16, 18);

        LinearLayout head = ui.row();
        String name = session.deviceName();
        String title = connected && name != null && !name.isEmpty() ? name : "Leaptic 戒指";
        TextView nameView = ui.text(title, 19, Ui.TEXT, true);
        ui.flex(head, nameView);
        if (connected) {
            TextView disconnectView = ui.text("断开", 14, Ui.TEXT, false);
            disconnectView.setGravity(Gravity.CENTER);
            ui.pad(disconnectView, 6, 8);
            disconnectView.setOnClickListener(v -> {
                ui.enable(disconnectView, false);
                session.disconnectByUser();
            });
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-2, -2);
            dp.rightMargin = ui.dp(8);
            head.addView(disconnectView, dp);
        }
        if (connected || nightSavingShown) {
            LinearLayout statusRow = ui.row();
            View dot = new View(host);
            android.graphics.drawable.GradientDrawable dotBg = new android.graphics.drawable.GradientDrawable();
            dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dotBg.setColor(statusColor);
            dot.setBackground(dotBg);
            statusRow.addView(dot, new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8)));
            ui.gap(statusRow, 6);
            statusRow.addView(ui.text(status, 13, statusColor, true));
            head.addView(statusRow);
        }
        card.addView(head);

        if (connected) {
            int battery = session.batteryForNotification();
            SyncEngine engine = session.syncEngine();
            long last = hasRing ? Math.max(engine.lastAutoSync(address), engine.lastFullSync(address)) : 0;
            String syncValue = last == 0 ? "--" : SyncEngine.stamp(last);
            String batteryValue = battery < 0 ? "--" : battery + "%";

            ui.gap(card, 12);
            deviceRow(card, "电量", batteryValue);
            deviceRow(card, "最近同步", syncValue);
            DeviceInfoStore info = session.deviceInfo();
            String mac = hasRing ? address : "";
            deviceRow(card, "固件", DeviceInfoStore.versionText(hasRing ? info.firmware(mac) : ""));
            boolean chargingKnown = hasRing && info.chargingKnown(mac);
            deviceRow(card, "充电中", DeviceInfoStore.chargingText(chargingKnown, chargingKnown && info.charging(mac)));

            if (engine.syncing()) {
                ui.gap(card, 8);
                android.widget.ProgressBar track = new android.widget.ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
                track.setIndeterminate(true);
                card.addView(track, new LinearLayout.LayoutParams(-1, ui.dp(4)));
            }

            ui.gap(card, 14);
            Button btn = ui.button("立即同步", true, this::syncNow);
            ui.enable(btn, state == RingClient.State.READY && !engine.syncing());
            btn.setMinHeight(ui.dp(50));
            card.addView(btn, new LinearLayout.LayoutParams(-1, -2));

            ui.gap(card, 11);
            TextView noteView = ui.text("后台每小时自动同步，打开 app 时同步一次", 12, Ui.TEXT2, false);
            noteView.setGravity(Gravity.CENTER);
            card.addView(noteView, new LinearLayout.LayoutParams(-1, -2));
        } else {
            ui.gap(card, 8);
            String sub = scanning ? "正在扫描附近设备" : connecting ? "正在连接戒指…" : "尚未连接戒指";
            card.addView(ui.text(sub, 14, Ui.TEXT2, false));

            ui.gap(card, 14);
            Button btn = searching
                    ? ui.button(connecting ? "取消连接" : "停止扫描", false, client::disconnect)
                    : ui.button("搜寻戒指", true, () -> beginBluetooth(hasRing ? address : null));
            btn.setMinHeight(ui.dp(50));
            card.addView(btn, new LinearLayout.LayoutParams(-1, -2));

            if (scanning) {
                ui.gap(card, 10);
                discoveries = ui.col();
                card.addView(discoveries);
                renderDevices();
                ui.gap(card, 6);
                Button footer = ui.button("断开", false, () -> {});
                ui.enable(footer, false);
                footer.setMinHeight(ui.dp(48));
                card.addView(footer, new LinearLayout.LayoutParams(-1, -2));
            }
            if (nightSavingShown) {
                ui.gap(card, 11);
                TextView nightNote = ui.text(NightPowerSaving.myPageNightNote(), 12, Ui.TEXT2, false);
                nightNote.setGravity(Gravity.CENTER);
                card.addView(nightNote, new LinearLayout.LayoutParams(-1, -2));
            }
        }

        root.addView(card);
        ui.gap(root, 10);
    }

    private void deviceRow(LinearLayout card, String label, String value) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 10);
        ui.flex(row, ui.text(label, 14, Ui.TEXT2, false));
        TextView v = ui.text(value, 14, Ui.TEXT, true);
        v.setGravity(Gravity.END);
        row.addView(v);
        card.addView(row);
    }

    private void paintSexChoice(Button button, boolean selected) {
        button.setText(selected ? "✓ " + button.getText().toString().replace("✓ ", "") : button.getText().toString().replace("✓ ", ""));
        button.setTextColor(selected ? Ui.ON_PRIMARY : Ui.TEXT);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Ui.RIPPLE),
                selected ? ui.outline(Ui.PRIMARY, Ui.PRIMARY, 2f, ui.buttonR()) : ui.outline(Ui.CARD2, Ui.LINE, 1.5f, ui.buttonR()),
                null));
    }
}
