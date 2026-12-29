package io.github.xleaptic;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.github.xleaptic.GestureActions.Action;
import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.RingTouch;

/**
 * 手势 tab (persistent page, formerly the full-page GesturePanel dialog).
 * Order: auto-switch toggle -> live scene card -> glasses/XiaoLink status -> enable button ->
 * four scheme cards -> scheme scope entry -> gesture preview. Editing dialogs are unchanged.
 */
final class GesturePage implements MainTab {
    private final MainActivity host;
    private final RingSession session;
    private final RingClient ring;
    private final Supplier<String> activeRing;
    private final BooleanSupplier ready;
    private final SharedPreferences preferences;
    private final Ui ui;
    private final LinearLayout root;
    private final TextView stateText, preview, glassesStatus, sceneTitle, sceneDetail;
    private final ThemedSwitch autoSwitch;
    private final Button modeButton;
    private final LinearLayout cards;

    private AlertDialog sceneDialog, editor;
    private LinearLayout sceneRows;
    private GestureSchemes.Scene editingScene;
    private GestureSchemes.Scene activeScene;
    private String editing;
    private Integer observed;
    private long generation;
    private boolean visible, closed, listening, reading;
    private final Runnable glassesListener = this::refreshStatus;
    private final Runnable mediaListener = this::refreshStatus;
    private final Runnable foregroundListener = this::refreshStatus;

    GesturePage(MainActivity host, RingSession session, Supplier<String> activeRing, BooleanSupplier ready) {
        this.host = host;
        this.session = session;
        this.ring = session.client;
        this.activeRing = activeRing;
        this.ready = ready;
        ui = new Ui(host);
        preferences = GestureActions.preferences(host);

        root = ui.col();
        ui.pad(root, 16, 6);

        LinearLayout autoRow = ui.row();
        ui.pad(autoRow, 14, 10);
        autoRow.setBackground(ui.shape(Ui.CARD, 14));
        LinearLayout autoText = ui.col();
        autoText.addView(ui.text("自动切换场景", 16, Ui.TEXT, true));
        autoText.addView(ui.text("按当前应用与播放状态自动选择方案", 12, Ui.TEXT2, false));
        ui.flex(autoRow, autoText);
        autoSwitch = new ThemedSwitch(host);
        autoSwitch.setChecked(GestureSchemes.autoSwitch(host));
        autoSwitch.setOnCheckedChangeListener((button, checked) -> {
            GestureSchemes.setAutoSwitch(host, checked);
            refreshStatus();
        });
        autoRow.addView(autoSwitch);
        root.addView(autoRow);
        ui.gap(root, 10);

        LinearLayout sceneCard = ui.col();
        ui.pad(sceneCard, 16, 14);
        sceneCard.setBackground(ui.shape(Ui.PRIMARY_CONTAINER, 16));
        sceneTitle = ui.text("当前场景：—", 17, Ui.ON_PRIMARY_CONTAINER, true);
        sceneDetail = ui.text("", 13, Ui.ON_PRIMARY_CONTAINER, false);
        sceneCard.addView(sceneTitle);
        ui.gap(sceneCard, 4);
        sceneCard.addView(sceneDetail);
        root.addView(sceneCard);
        ui.gap(root, 12);

        glassesStatus = ui.text("", 13, Ui.TEXT, false);
        root.addView(glassesStatus);
        ui.gap(root, 10);

        modeButton = ui.button("启用自定义手势", true, this::toggle);
        modeButton.setEnabled(false);
        root.addView(modeButton);
        ui.gap(root, 6);
        stateText = ui.text("等待读取戒指模式…", 13, Ui.TEXT2, false);
        root.addView(stateText);

        ui.section(root, "触控方案");
        cards = ui.col();
        root.addView(cards);
        ui.gap(root, 4);
        root.addView(ui.text("每个方案独立保存；仅调整手势映射，不改变戒指触控模式，也不影响系统触控。", 13, Ui.TEXT2, false));
        ui.gap(root, 10);

        LinearLayout scopeRow = ui.row();
        ui.pad(scopeRow, 16, 13);
        ui.click(scopeRow, () -> host.startActivity(new Intent(host, SchemeScopeActivity.class)), Ui.CARD, 14);
        LinearLayout scopeText = ui.col();
        scopeText.addView(ui.text("方案手势作用域", 16, Ui.TEXT, true));
        scopeText.addView(ui.text("自定义音乐 / 短视频 / 桌面方案生效的应用", 12, Ui.TEXT2, false));
        ui.flex(scopeRow, scopeText);
        scopeRow.addView(ui.text("›", 16, Ui.TEXT2, false));
        root.addView(scopeRow);
        ui.gap(root, 14);

        preview = ui.text("手势预览：等待戒指手势…", 13, Ui.TEXT2, false);
        root.addView(preview);
        ui.gap(root, 18);

        refreshStatus();
    }

    @Override public android.view.View view() { return root; }

    boolean isVisible() { return visible && !closed; }

    @Override public void onShown() {
        if (closed || visible) return;
        visible = true;
        // An automatic sync would occupy the ring command queue: yield to the user on this page.
        session.prepareForUserAction();
        ring.clearPendingGestures();
        startListeners();
        refreshStatus();
        refreshMode();
    }

    @Override public void onHidden() {
        if (!visible) return;
        visible = false;
        stopListeners();
        ring.clearPendingGestures();
        // Resume a manual/backfill sync that was deferred when the user entered this page.
        session.syncEngine().onUserActionFinished();
    }

    void close() {
        closed = true;
        visible = false;
        generation++;
        stopListeners();
        if (editor != null) { editor.dismiss(); editor = null; }
        if (sceneDialog != null) { sceneDialog.dismiss(); sceneDialog = null; }
        ring.clearPendingGestures();
        editingScene = null;
    }

    private void startListeners() {
        if (listening) return;
        GlassesMode.get(host).addListener(glassesListener);
        MediaState.get(host).addListener(mediaListener);
        RingControlService.addForegroundListener(foregroundListener);
        listening = true;
    }

    private void stopListeners() {
        if (!listening) return;
        GlassesMode.get(host).removeListener(glassesListener);
        MediaState.get(host).removeListener(mediaListener);
        RingControlService.removeForegroundListener(foregroundListener);
        listening = false;
    }

    /** Session state changed; refresh status and re-read the ring gesture mode when it becomes ready. */
    void onRingState(RingClient.State next, String detail) {
        if (closed || !visible) return;
        refreshStatus();
        if (next == RingClient.State.READY) {
            if (session.syncEngine().syncing()) {
                // The sync occupies the ring command queue; re-read once the engine finishes.
                if (!reading) {
                    modeButton.setEnabled(false);
                    stateText.setText("正在同步戒指数据，完成后读取手势模式…");
                }
            } else if (observed == null && !reading) {
                refreshMode();
            }
        } else if (next != RingClient.State.SYNCING) {
            observed = null;
            reading = false;
            modeButton.setEnabled(false);
            stateText.setText("戒指尚未就绪，连接后自动读取手势模式。");
        }
    }

    /** SyncEngine state changed while the page is visible (e.g. the READY auto sync just finished). */
    void onEngineChanged() {
        if (closed || !visible) return;
        if (session.syncEngine().syncing()) return;
        if (observed == null && !reading && session.state() == RingClient.State.READY) refreshMode();
    }

    /** Glasses / XiaoLink / media / foreground changed while the page is visible. */
    void refreshStatus() {
        if (closed) return;
        SceneStatus.Snapshot snapshot = SceneStatus.current(host, session);
        activeScene = snapshot.scene;
        sceneTitle.setText(snapshot.title());
        sceneDetail.setText(snapshot.detail());
        GlassesMode g = GlassesMode.get(host);
        glassesStatus.setText("眼镜蓝牙：" + (g.bluetoothConnected() ? "已连接" : "未连接")
                + "　·　XiaoLink 后台：" + g.xiaolinkLabel());
        renderSceneCards();
    }

    private void toast(String text) {
        host.toast(text);
    }

    private static String label(Gesture gesture) {
        switch (gesture) {
            case SWIPE_UP: return "上滑";
            case SWIPE_DOWN: return "下滑";
            case SINGLE_TAP: return "单击";
            case DOUBLE_TAP: return "双击";
            case TRIPLE_TAP: return "三击";
            case LONG_PRESS: return "长按";
            default: throw new AssertionError(gesture);
        }
    }

    private void refreshMode() {
        if (closed) return;
        editing = activeRing.get();
        final long token = ++generation;
        observed = null;
        reading = false;
        if (editing == null || editing.isEmpty()) {
            modeButton.setEnabled(false);
            stateText.setText("请先在「我的」连接戒指。");
            return;
        }
        if (!ready.getAsBoolean()) {
            modeButton.setEnabled(false);
            stateText.setText(session.state() == RingClient.State.SYNCING
                    ? "正在同步戒指数据，完成后读取手势模式…" : "戒指尚未就绪，连接后读取手势模式。");
            return;
        }
        if (session.syncEngine().syncing()) {
            modeButton.setEnabled(false);
            stateText.setText("正在同步戒指数据，完成后读取手势模式…");
            return;
        }
        reading = true;
        stateText.setText("正在读取戒指模式…");
        ring.readGestureMode(mode -> {
            if (token != generation || closed) return;
            reading = false;
            observed = mode;
            updateMode();
        });
    }

    private void updateMode() {
        if (modeButton == null || closed) return;
        boolean claimed = GestureActions.enabled(preferences, editing);
        boolean recovery = editing != null && preferences.contains(editing + ".previous") && !claimed;
        if (observed == null) {
            stateText.setText("无法读取戒指模式，请重新连接后再试。");
            modeButton.setEnabled(false);
            return;
        }
        if (claimed && observed != RingTouch.EVENT_MODE) {
            preferences.edit().remove(editing + ".enabled").remove(editing + ".previous").apply();
            session.setChangingMode(false);
            claimed = false;
        }
        stateText.setText(claimed ? "自定义手势已启用。\n连续 5 分钟没有触控操作，戒指触控会休眠。双击戒指触控区即可唤醒，再做手势。"
                : recovery ? "上次切换未确认，可以恢复先前模式。"
                : "启用后，戒指将发送手势事件。停用可恢复启用前的触控模式。");
        modeButton.setText(claimed || recovery ? "停用并恢复原模式" : "启用自定义手势");
        modeButton.setEnabled(true);
    }

    private void toggle() {
        if (!ready.getAsBoolean() || observed == null || editing == null || !editing.equals(activeRing.get())) {
            toast("请重新连接戒指");
            return;
        }
        session.prepareForUserAction();
        final String address = editing;
        final long token = generation;
        modeButton.setEnabled(false);
        ring.readGestureMode(current -> {
            if (closed || token != generation) return;
            if (current == null) {
                observed = null;
                updateMode();
                return;
            }
            boolean enabling = !preferences.contains(address + ".previous")
                    && !GestureActions.enabled(preferences, address);
            int target;
            if (enabling) {
                preferences.edit().putInt(address + ".previous", current).apply();
                target = RingTouch.EVENT_MODE;
            } else {
                target = preferences.getInt(address + ".previous", current);
                if (current != RingTouch.EVENT_MODE && current != 0) target = current;
            }
            final int requested = target;
            session.setChangingMode(true);
            Consumer<Boolean> done = ok -> {
                if (ok) {
                    SharedPreferences.Editor edit = preferences.edit();
                    if (enabling) edit.putBoolean(address + ".enabled", true);
                    else edit.remove(address + ".enabled").remove(address + ".previous");
                    edit.apply();
                }
                session.setChangingMode(false);
                if (token == generation && !closed) {
                    observed = ok ? requested : null;
                    updateMode();
                    if (!ok) stateText.setText("戒指未确认切换。请稍后重试，或重新进入此页读取状态。");
                }
            };
            if (current == requested) done.accept(true);
            else ring.writeGestureMode(requested, done);
        });
    }

    boolean preview(String address, Gesture gesture) {
        if (!closed && visible && editing != null && editing.equals(address)) {
            preview.setText("刚刚识别到 " + label(gesture) + "　"
                    + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
            return true;
        }
        return false;
    }

    // ---- scheme cards & editor dialogs (logic unchanged from GesturePanel) ----

    private void renderSceneCards() {
        if (cards == null) return;
        cards.removeAllViews();
        GestureSchemes.Scene highlighted = activeScene != null ? activeScene : GestureSchemes.currentScene(host);
        for (GestureSchemes.Scene scene : GestureSchemes.Scene.values()) {
            boolean selected = scene == highlighted;
            LinearLayout card = ui.col();
            ui.pad(card, 16, 13);
            ui.click(card, () -> openSceneEditor(scene), selected ? Ui.PRIMARY_CONTAINER : Ui.CARD, 16);
            card.addView(ui.text(scene.label, 19, selected ? Ui.ON_PRIMARY_CONTAINER : Ui.TEXT, true));
            ui.gap(card, 3);
            card.addView(ui.text(scene.condition, 13, selected ? Ui.ON_PRIMARY_CONTAINER : Ui.TEXT2, false));
            ui.gap(card, 5);
            card.addView(ui.text(GestureSchemes.summary(host, scene), 13,
                    selected ? Ui.ON_PRIMARY_CONTAINER_2 : Ui.TEXT2, false));
            ui.gap(card, 5);
            card.addView(ui.text("编辑手势  ›", 13, selected ? Ui.ON_PRIMARY_CONTAINER : Ui.PRIMARY, true));
            cards.addView(card);
            ui.gap(cards, 8);
        }
    }

    private void openSceneEditor(GestureSchemes.Scene scene) {
        GestureSchemes.setCurrentScene(host, scene);
        refreshStatus();
        if (sceneDialog != null && sceneDialog.isShowing()) sceneDialog.dismiss();
        editingScene = scene;
        LinearLayout form = ui.col(); ui.pad(form, 20, 10);
        form.addView(ui.text(scene.label, 16, Ui.TEXT, true));
        form.addView(ui.text(scene.condition + " · 单独保存", 13, Ui.TEXT2, false));
        ui.gap(form, 10);
        sceneRows = ui.col(); form.addView(sceneRows); renderSceneRows();
        ui.gap(form, 6);
        form.addView(ui.text("点击任意手势修改动作；只影响戒指事件映射，不改变戒指原始触控模式。",
                13, Ui.TEXT2, false));
        ui.gap(form, 8);
        Button reset = ui.button("恢复本方案默认", false, () -> {
            if (editingScene == null) return;
            GestureSchemes.resetScene(host, editingScene);
            renderSceneRows();
            refreshStatus();
            toast("已恢复默认手势");
        });
        form.addView(reset);
        ScrollView scroll = new ScrollView(host); scroll.addView(form);
        sceneDialog = Ui.dialog(host).setTitle("编辑手势方案").setView(scroll)
                .setPositiveButton("关闭", null).show();
        sceneDialog.setOnDismissListener(dialog -> {
            sceneDialog = null;
            sceneRows = null;
        });
    }

    private void renderSceneRows() {
        if (sceneRows == null || editingScene == null) return;
        sceneRows.removeAllViews();
        for (Gesture gesture : Gesture.values()) {
            String text = label(gesture) + "　·　" + GestureSchemes.label(host, editingScene, gesture);
            LinearLayout row = ui.row();
            row.setBackground(ui.shape(Ui.CARD2, ui.buttonR()));
            ui.pad(row, 16, 10);
            TextView rowText = ui.text(text, 15, Ui.PRIMARY, false);
            rowText.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.addView(rowText);
            row.setOnClickListener(v -> pickSceneAction(gesture));
            sceneRows.addView(row); ui.gap(sceneRows, 4);
        }
    }

    private void pickSceneAction(Gesture gesture) {
        if (editingScene == null) return;
        Action[] values = GestureSchemes.availableActions(editingScene);
        String[] options = new String[values.length];
        int current = 0;
        Action selectedAction = GestureSchemes.action(host, editingScene, gesture);
        for (int i = 0; i < values.length; i++) {
            options[i] = values[i].label;
            if (values[i] == selectedAction) current = i;
        }
        ArrayAdapter<String> actionAdapter = new ArrayAdapter<String>(host,
                android.R.layout.simple_list_item_single_choice, android.R.id.text1, options) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View root = super.getView(position, convertView, parent);
                android.content.res.ColorStateList tint =
                        android.content.res.ColorStateList.valueOf(Ui.PRIMARY);
                android.widget.RadioButton radio = root.findViewById(android.R.id.button1);
                if (radio != null) {
                    radio.setButtonTintList(tint);
                } else if (root instanceof android.widget.CheckedTextView) {
                    ((android.widget.CheckedTextView) root).setCheckMarkTintList(tint);
                }
                TextView tv = (TextView) root;
                tv.setTextSize(15);
                tv.setTextColor(Ui.TEXT);
                return root;
            }
        };
        editor = Ui.dialog(host).setTitle(label(gesture) + "执行的动作")
                .setSingleChoiceItems(actionAdapter, current, (dialog, i) -> {
                    dialog.dismiss();
                    chooseAction(gesture, values[i]);
                }).setNegativeButton("取消", null).show();
        editor.setOnDismissListener(dialog -> editor = null);
    }

    private void chooseAction(Gesture gesture, Action selected) {
        if (selected == Action.LAUNCH || selected == Action.SHUTTER) pickApp(gesture, selected);
        else if (selected == Action.TAP) pickPosition(gesture, Action.TAP, null, null);
        else if (selected == Action.BROADCAST) pickAutomation(gesture);
        else saveScene(gesture, selected, null, selected.label, null, null);
    }

    private void saveScene(Gesture gesture, Action selected, String argument, String title, Integer x, Integer y) {
        if (editingScene == null) return;
        GestureSchemes.set(host, editingScene, gesture, selected, argument, title, x, y);
        renderSceneRows();
        refreshStatus();
    }

    private void pickApp(Gesture gesture, Action selected) {
        if (editingScene == null) return;
        boolean camera = selected == Action.SHUTTER;
        List<InstalledApps.Entry> apps = camera ? InstalledApps.camera(host) : InstalledApps.launchable(host);
        if (apps.isEmpty()) {
            toast(camera ? "未找到支持系统拍照的相机应用" : "未找到可打开的应用");
            return;
        }
        final Gesture targetGesture = gesture;
        final Action targetAction = selected;
        final InstalledApps.Entry[] chosen = { null };
        final Button[] confirmButton = { null };
        final TextView[] feedback = { null };
        LinearLayout form = ui.col(); ui.pad(form, 20, 8);
        EditText search = new EditText(host);
        search.setHint(camera ? "搜索相机应用名称或包名" : "搜索应用名称或包名");
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setTextSize(15);
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.TEXT2);
        form.addView(search);
        ui.gap(form, 4);
        feedback[0] = ui.text("请选择应用；选中后颜色加深，再点击「确认」生效", 12, Ui.TEXT2, false);
        form.addView(feedback[0]);
        ui.gap(form, 6);
        ScrollView scroll = new ScrollView(host);
        LinearLayout rows = ui.col();
        scroll.addView(rows);
        form.addView(scroll, new LinearLayout.LayoutParams(-1, ui.dp(360)));
        final Consumer<InstalledApps.Entry>[] pickRef = new Consumer[1];
        Consumer<InstalledApps.Entry> onPick = entry -> {
            chosen[0] = entry;
            renderAppPickerRows(rows, apps, search.getText() == null ? "" : search.getText().toString(), chosen[0], pickRef[0]);
            feedback[0].setText("已选择：" + entry.label + "（" + entry.pkg + "），点击「确认」生效");
            feedback[0].setTextColor(Ui.PRIMARY);
            if (confirmButton[0] != null) ui.enable(confirmButton[0], true);
        };
        pickRef[0] = onPick;
        renderAppPickerRows(rows, apps, "", null, onPick);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                renderAppPickerRows(rows, apps, s == null ? "" : s.toString(), chosen[0], onPick);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        AlertDialog dialog = Ui.dialog(host).setTitle(camera ? "选择相机应用" : "选择要打开的应用")
                .setView(form).setPositiveButton("确认", null).setNegativeButton("取消", null).show();
        confirmButton[0] = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        ui.enable(confirmButton[0], false);
        confirmButton[0].setOnClickListener(v -> {
            if (chosen[0] == null) {
                toast("请先选择应用");
                return;
            }
            InstalledApps.Entry picked = chosen[0];
            dialog.dismiss();
            if (camera) pickPosition(targetGesture, targetAction, picked.pkg, picked.label);
            else saveScene(targetGesture, targetAction, picked.pkg, "打开 " + picked.label, null, null);
        });
        editor = dialog;
        editor.setOnDismissListener(d -> editor = null);
    }

    private void renderAppPickerRows(LinearLayout rows, List<InstalledApps.Entry> apps, String query,
                                     InstalledApps.Entry selected, Consumer<InstalledApps.Entry> onPick) {
        rows.removeAllViews();
        final Consumer<InstalledApps.Entry> callback = onPick != null ? onPick : entry -> {};
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (InstalledApps.Entry entry : apps) {
            if (!q.isEmpty() && !entry.label.toLowerCase(Locale.ROOT).contains(q)
                    && !entry.pkg.toLowerCase(Locale.ROOT).contains(q)) continue;
            boolean isSelected = selected != null && selected.pkg.equals(entry.pkg);
            LinearLayout row = ui.row();
            row.setBackground(ui.shape(isSelected ? Ui.PRIMARY : Ui.CARD2, ui.buttonR()));
            ui.pad(row, 16, 10);
            LinearLayout texts = ui.col();
            TextView rowLabel = ui.text(entry.label, 15, isSelected ? Ui.ON_PRIMARY : Ui.PRIMARY, false);
            TextView rowPkg = ui.text(entry.pkg, 12, Ui.TEXT2, false);
            texts.addView(rowLabel);
            texts.addView(rowPkg);
            ui.flex(row, texts);
            row.setOnClickListener(v -> callback.accept(entry));
            rows.addView(row); ui.gap(rows, 4);
            shown++;
        }
        if (shown == 0) rows.addView(ui.text("未找到匹配应用，请更换关键词", 14, Ui.TEXT2, false));
    }

    private void pickPosition(Gesture gesture, Action selected, String cameraPackage, String cameraName) {
        if (editingScene == null) return;
        boolean sameTarget = GestureSchemes.action(host, editingScene, gesture) == selected
                && java.util.Objects.equals(cameraPackage, GestureSchemes.argument(host, editingScene, gesture));
        LinearLayout form = ui.col(); ui.pad(form, 20, 8);
        form.addView(ui.text("坐标从屏幕左上角起算。请填写 0–100 的整数，按实际使用的屏幕方向校准。"
                + (cameraPackage == null ? "" : "请先打开 " + cameraName + " 的拍照取景界面，再用戒指点按快门。"),
                14, Ui.TEXT2, false));
        EditText x = coordinate(form, "横向位置（%）", sameTarget
                ? GestureSchemes.coordinate(host, editingScene, gesture, "x", 50) : 50);
        EditText y = coordinate(form, "纵向位置（%）", sameTarget
                ? GestureSchemes.coordinate(host, editingScene, gesture, "y", 50) : 50);
        AlertDialog dialog = Ui.dialog(host)
                .setTitle(cameraPackage == null ? "设置点按位置" : "设置快门位置").setView(form)
                .setPositiveButton("保存", null).setNegativeButton("取消", null).show();
        editor = dialog;
        dialog.setOnDismissListener(d -> editor = null);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Integer horizontal = percent(x), vertical = percent(y);
            if (horizontal == null || vertical == null) return;
            String prefix = cameraPackage == null ? selected.label : "快门 · " + cameraName;
            saveScene(gesture, selected, cameraPackage,
                    prefix + "（" + horizontal + "%，" + vertical + "%）", horizontal, vertical);
            dialog.dismiss();
        });
    }

    private EditText coordinate(LinearLayout form, String label, int value) {
        EditText input = new EditText(host);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setTextSize(15);
        input.setText(String.format(Locale.getDefault(), "%d", value));
        input.setContentDescription(label);
        form.addView(ui.text(label, 14, Ui.TEXT, false));
        form.addView(input);
        return input;
    }

    private static Integer percent(EditText input) {
        try {
            int value = Integer.parseInt(input.getText().toString());
            if (value >= 0 && value <= 100) return value;
        } catch (NumberFormatException e) {
            // Empty and overflowing input use the same validation message.
        }
        input.setError("请输入 0–100 的整数");
        return null;
    }

    private void pickAutomation(Gesture gesture) {
        if (editingScene == null) return;
        LinearLayout form = ui.col(); ui.pad(form, 20, 8);
        form.addView(ui.text("接收应用监听 io.github.xleaptic.action.RING_GESTURE。字符串参数 gesture 为 "
                + gesture.name() + "。", 14, Ui.TEXT2, false));
        EditText input = new EditText(host);
        input.setSingleLine(); input.setHint("接收应用包名");
        input.setTextSize(15);
        String current = GestureSchemes.argument(host, editingScene, gesture);
        if (GestureSchemes.action(host, editingScene, gesture) == Action.BROADCAST && current != null) {
            input.setText(current);
        }
        form.addView(input);
        AlertDialog dialog = Ui.dialog(host).setTitle("定向发送手势广播")
                .setView(form).setPositiveButton("保存", null).setNegativeButton("取消", null).show();
        editor = dialog;
        dialog.setOnDismissListener(d -> editor = null);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String pkg = input.getText().toString().trim();
            if (!pkg.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) {
                input.setError("请输入完整的 Android 包名");
                return;
            }
            saveScene(gesture, Action.BROADCAST, pkg, "通知 " + pkg, null, null);
            dialog.dismiss();
        });
    }
}