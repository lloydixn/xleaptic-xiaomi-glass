package io.github.xleaptic;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.GestureActions.Action;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.RingTouch;

final class GesturePanel {
    private final Activity activity;
    private final RingSession session;
    private final RingClient ring;
    private final Supplier<String> activeRing;
    private final BooleanSupplier ready;
    private final SharedPreferences preferences;
    private final Ui ui;
    private AlertDialog panel, sceneDialog, editor;
    private TextView stateText, preview, glassesStatus;
    private Button modeButton;
    private Switch autoSwitch;
    private LinearLayout cards, sceneRows;
    private String editing;
    private GestureSchemes.Scene editingScene;
    private Integer observed;
    private long generation;
    private final Runnable glassesListener = this::updateGlassesStatus;
    private boolean glassesListening;

    GesturePanel(Activity activity, RingSession session, Supplier<String> activeRing, BooleanSupplier ready) {
        this.activity = activity;
        this.session = session;
        ring = session.client;
        this.activeRing = activeRing;
        this.ready = ready;
        ui = new Ui(activity);
        preferences = GestureActions.preferences(activity);
    }

    void close() {
        generation++;
        stopGlassesListener();
        if (editor != null) { editor.dismiss(); editor = null; }
        if (sceneDialog != null) { sceneDialog.dismiss(); sceneDialog = null; }
        if (panel != null && panel.isShowing()) {
            ring.clearPendingGestures();
            panel.dismiss();
        }
        glassesStatus = null;
        cards = null;
        sceneRows = null;
        editingScene = null;
    }

    private void stopGlassesListener() {
        if (glassesListening) {
            GlassesMode.get(activity).removeListener(glassesListener);
            glassesListening = false;
        }
    }

    private void toast(String text) {
        if (!activity.isDestroyed()) android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_LONG).show();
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

    /** 兼容 MainActivity 的刷新调用：权限入口已全部迁移到「其他设置」页。 */
    void updatePermission() {}

    void open() {
        ring.clearPendingGestures();
        editing = activeRing.get();
        final long token = ++generation;
        observed = null;
        LinearLayout form = ui.col(); ui.pad(form, 20, 10);
        stateText = ui.text("正在读取戒指模式…", 15, Ui.INK, false); form.addView(stateText);
        ui.gap(form, 6);
        glassesStatus = ui.text("", 14, Ui.INK, false); form.addView(glassesStatus);
        ui.gap(form, 8);
        modeButton = ui.button("启用自定义手势", true, this::toggle);
        modeButton.setEnabled(false); form.addView(modeButton);
        ui.gap(form, 8);

        LinearLayout autoRow = ui.row();
        ui.pad(autoRow, 12, 9);
        autoRow.setBackground(ui.shape(Ui.WHITE, 12));
        LinearLayout autoText = ui.col();
        autoText.addView(ui.text("自动切换场景", 15, Ui.INK, false));
        autoText.addView(ui.text("按当前应用与播放状态自动选择方案", 12, Ui.MUTED, false));
        ui.flex(autoRow, autoText);
        autoSwitch = new Switch(activity);
        autoSwitch.setChecked(GestureSchemes.autoSwitch(activity));
        autoSwitch.setOnCheckedChangeListener((button, checked) -> {
            GestureSchemes.setAutoSwitch(activity, checked);
            updateGlassesStatus();
        });
        autoRow.addView(autoSwitch);
        form.addView(autoRow);

        ui.gap(form, 14);
        form.addView(ui.text("触控方案", 19, Ui.INK, true));
        ui.gap(form, 8);
        cards = ui.col(); form.addView(cards); renderSceneCards();
        ui.gap(form, 6);
        form.addView(ui.text("每个方案独立保存；仅调整手势映射，不改变戒指触控模式，也不影响系统触控。",
                13, Ui.MUTED, false));
        ui.gap(form, 8);
        preview = ui.text("手势预览：等待戒指手势…", 13, Ui.MUTED, false); form.addView(preview);

        GlassesMode.get(activity).addListener(glassesListener);
        glassesListening = true;
        updateGlassesStatus();

        ScrollView scroll = new ScrollView(activity); scroll.addView(form);
        panel = new AlertDialog.Builder(activity).setTitle("手势与动作").setView(scroll)
                .setPositiveButton("关闭预览", null).show();
        panel.setOnDismissListener(dialog -> {
            if (generation == token) {
                ring.clearPendingGestures();
                stopGlassesListener();
                glassesStatus = null;
                cards = null;
                preview = null;
            }
        });
        ring.readGestureMode(mode -> {
            if (token != generation || panel == null || !panel.isShowing()) return;
            observed = mode;
            updateMode();
        });
    }

    private void renderSceneCards() {
        if (cards == null) return;
        cards.removeAllViews();
        GestureSchemes.Scene current = GestureSchemes.currentScene(activity);
        for (GestureSchemes.Scene scene : GestureSchemes.Scene.values()) {
            boolean selected = scene == current;
            LinearLayout card = ui.col();
            ui.pad(card, 16, 13);
            ui.click(card, () -> openSceneEditor(scene), selected ? Ui.FOREST : Ui.WHITE, 16);
            card.addView(ui.text(scene.label, 19, selected ? Ui.WHITE : Ui.INK, true));
            ui.gap(card, 3);
            card.addView(ui.text(scene.condition, 13, selected ? Ui.MINT : Ui.MUTED, false));
            ui.gap(card, 5);
            card.addView(ui.text(GestureSchemes.summary(activity, scene), 13,
                    selected ? 0xffd0ded2 : Ui.MUTED, false));
            ui.gap(card, 5);
            card.addView(ui.text("编辑手势  ›", 13, selected ? Ui.MINT : Ui.GREEN, true));
            cards.addView(card);
            ui.gap(cards, 8);
        }
    }

    private void openSceneEditor(GestureSchemes.Scene scene) {
        GestureSchemes.setCurrentScene(activity, scene);
        renderSceneCards();
        if (sceneDialog != null && sceneDialog.isShowing()) sceneDialog.dismiss();
        editingScene = scene;
        LinearLayout form = ui.col(); ui.pad(form, 20, 10);
        form.addView(ui.text(scene.label, 18, Ui.INK, true));
        form.addView(ui.text(scene.condition + " · 单独保存", 13, Ui.MUTED, false));
        ui.gap(form, 10);
        sceneRows = ui.col(); form.addView(sceneRows); renderSceneRows();
        ui.gap(form, 6);
        form.addView(ui.text("点击任意手势修改动作；只影响戒指事件映射，不改变戒指原始触控模式。",
                13, Ui.MUTED, false));
        ui.gap(form, 8);
        Button reset = ui.button("恢复本方案默认", false, () -> {
            if (editingScene == null) return;
            GestureSchemes.resetScene(activity, editingScene);
            renderSceneRows();
            renderSceneCards();
            toast("已恢复默认手势");
        });
        form.addView(reset);
        ScrollView scroll = new ScrollView(activity); scroll.addView(form);
        sceneDialog = new AlertDialog.Builder(activity).setTitle("编辑手势方案").setView(scroll)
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
            String text = label(gesture) + "　·　" + GestureSchemes.label(activity, editingScene, gesture);
            Button row = ui.button(text, false, () -> pickSceneAction(gesture));
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            sceneRows.addView(row); ui.gap(sceneRows, 4);
        }
    }

    private void pickSceneAction(Gesture gesture) {
        if (editingScene == null) return;
        Action[] values = GestureSchemes.availableActions(editingScene);
        String[] options = new String[values.length];
        int current = 0;
        Action selectedAction = GestureSchemes.action(activity, editingScene, gesture);
        for (int i = 0; i < values.length; i++) {
            options[i] = values[i].label;
            if (values[i] == selectedAction) current = i;
        }
        editor = new AlertDialog.Builder(activity).setTitle(label(gesture) + "执行的动作")
                .setSingleChoiceItems(options, current, (dialog, i) -> {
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
        GestureSchemes.set(activity, editingScene, gesture, selected, argument, title, x, y);
        renderSceneRows();
        renderSceneCards();
    }

    private void pickApp(Gesture gesture, Action selected) {
        if (editingScene == null) return;
        boolean camera = selected == Action.SHUTTER;
        List<InstalledApps.Entry> apps = camera ? InstalledApps.camera(activity) : InstalledApps.launchable(activity);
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
        EditText search = new EditText(activity);
        search.setHint(camera ? "搜索相机应用名称或包名" : "搜索应用名称或包名");
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        form.addView(search);
        ui.gap(form, 4);
        feedback[0] = ui.text("请选择应用；选中后颜色加深，再点击「确认」生效", 12, Ui.MUTED, false);
        form.addView(feedback[0]);
        ui.gap(form, 6);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout rows = ui.col();
        scroll.addView(rows);
        form.addView(scroll, new LinearLayout.LayoutParams(-1, ui.dp(360)));
        final Consumer<InstalledApps.Entry>[] pickRef = new Consumer[1];
        Consumer<InstalledApps.Entry> onPick = entry -> {
            chosen[0] = entry;
            renderAppPickerRows(rows, apps, search.getText() == null ? "" : search.getText().toString(), chosen[0], pickRef[0]);
            feedback[0].setText("已选择：" + entry.label + "（" + entry.pkg + "），点击「确认」生效");
            feedback[0].setTextColor(Ui.GREEN);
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
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(camera ? "选择相机应用" : "选择要打开的应用")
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
            Button row = ui.button(entry.label + "\n" + entry.pkg, isSelected, () -> callback.accept(entry));
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            rows.addView(row); ui.gap(rows, 4);
            shown++;
        }
        if (shown == 0) rows.addView(ui.text("未找到匹配应用，请更换关键词", 14, Ui.MUTED, false));
    }

    private void pickPosition(Gesture gesture, Action selected, String cameraPackage, String cameraName) {
        if (editingScene == null) return;
        String key = GestureSchemes.key(editingScene, gesture);
        boolean sameTarget = GestureSchemes.action(activity, editingScene, gesture) == selected
                && java.util.Objects.equals(cameraPackage, GestureSchemes.argument(activity, editingScene, gesture));
        LinearLayout form = ui.col(); ui.pad(form, 20, 8);
        form.addView(ui.text("坐标从屏幕左上角起算。请填写 0–100 的整数，按实际使用的屏幕方向校准。"
                + (cameraPackage == null ? "" : "请先打开 " + cameraName + " 的拍照取景界面，再用戒指点按快门。"),
                14, Ui.MUTED, false));
        EditText x = coordinate(form, "横向位置（%）", sameTarget
                ? GestureSchemes.coordinate(activity, editingScene, gesture, "x", 50) : 50);
        EditText y = coordinate(form, "纵向位置（%）", sameTarget
                ? GestureSchemes.coordinate(activity, editingScene, gesture, "y", 50) : 50);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(cameraPackage == null ? "设置点按位置" : "设置快门位置").setView(form)
                .setPositiveButton("保存", null).setNegativeButton("取消", null).show();
        editor = dialog;
        dialog.setOnDismissListener(d -> editor = null);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Integer horizontal = percent(x), vertical = percent(y);
            if (horizontal == null || vertical == null) return;
            String label = cameraPackage == null ? selected.label : "快门 · " + cameraName;
            saveScene(gesture, selected, cameraPackage,
                    label + "（" + horizontal + "%，" + vertical + "%）", horizontal, vertical);
            dialog.dismiss();
        });
    }

    private EditText coordinate(LinearLayout form, String label, int value) {
        EditText input = new EditText(activity);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.format(Locale.getDefault(), "%d", value));
        input.setContentDescription(label);
        form.addView(ui.text(label, 14, Ui.INK, false));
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
                + gesture.name() + "。", 14, Ui.MUTED, false));
        EditText input = new EditText(activity);
        input.setSingleLine(); input.setHint("接收应用包名");
        String current = GestureSchemes.argument(activity, editingScene, gesture);
        if (GestureSchemes.action(activity, editingScene, gesture) == Action.BROADCAST && current != null) {
            input.setText(current);
        }
        form.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("定向发送手势广播")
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

    private void updateGlassesStatus() {
        if (glassesStatus == null) return;
        GlassesMode g = GlassesMode.get(activity);
        MediaState.Kind media = MediaState.get(activity).musicKind(null);
        String scheme;
        if (g.active()) scheme = "小米 AI 眼镜专属触控";
        else if (media == MediaState.Kind.PLAYING) scheme = "日常手势 · 音乐播放路由";
        else scheme = "日常手势 · 音乐 / 短视频路由";
        glassesStatus.setText("眼镜蓝牙：" + (g.bluetoothConnected() ? "已连接" : "未连接")
                + "\nXiaoLink 后台：" + g.xiaolinkLabel()
                + "\n当前场景：" + scheme);
    }

    private void updateMode() {
        if (modeButton == null) return;
        boolean claimed = GestureActions.enabled(preferences, editing);
        boolean recovery = preferences.contains(editing + ".previous") && !claimed;
        if (observed == null) {
            stateText.setText("无法读取戒指模式，请重新连接后再试。");
            modeButton.setEnabled(false); return;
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
        if (!ready.getAsBoolean() || observed == null || !editing.equals(activeRing.get())) {
            toast("请重新连接戒指"); return;
        }
        final String address = editing;
        final long token = generation;
        modeButton.setEnabled(false);
        ring.readGestureMode(current -> {
            if (token != generation || panel == null || !panel.isShowing()) return;
            if (current == null) { observed = null; updateMode(); return; }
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
            java.util.function.Consumer<Boolean> done = ok -> {
                if (ok) {
                    SharedPreferences.Editor edit = preferences.edit();
                    if (enabling) edit.putBoolean(address + ".enabled", true);
                    else edit.remove(address + ".enabled").remove(address + ".previous");
                    edit.apply();
                }
                session.setChangingMode(false);
                if (token == generation && panel != null && panel.isShowing()) {
                    observed = ok ? requested : null;
                    updateMode();
                    if (!ok) stateText.setText("戒指未确认切换。重新打开此页可读取状态并恢复。");
                }
            };
            if (current == requested) done.accept(true);
            else ring.writeGestureMode(requested, done);
        });
    }

    boolean preview(String address, Gesture gesture) {
        if (panel != null && panel.isShowing() && editing != null && editing.equals(address)) {
            if (preview != null) {
                preview.setText("刚刚识别到 " + label(gesture) + "　"
                        + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
            }
            return true;
        }
        return false;
    }
}