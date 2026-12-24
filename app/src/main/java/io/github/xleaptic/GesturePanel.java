package io.github.xleaptic;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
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
    private AlertDialog panel, editor;
    private TextView stateText, preview, glassesStatus;
    private Button modeButton, permissionButton, listenerButton, selfHealButton;
    private LinearLayout rows;
    private String editing;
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
        if (editor != null) editor.dismiss();
        if (panel != null && panel.isShowing()) {
            ring.clearPendingGestures();
            panel.dismiss();
        }
        glassesStatus = null;
        listenerButton = null;
        selfHealButton = null;
    }

    private void stopGlassesListener() {
        if (glassesListening) {
            GlassesMode.get(activity).removeListener(glassesListener);
            glassesListening = false;
        }
    }
    private void toast(String text) {
        if (!activity.isDestroyed()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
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
    private Action action(String address, Gesture gesture) {
        return GestureActions.action(preferences, address + "." + gesture);
    }
    private boolean enabled(String address) { return GestureActions.enabled(preferences, address); }
    private boolean visible(long token) {
        return token == generation && panel != null && panel.isShowing() && editing.equals(activeRing.get());
    }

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
        permissionButton = ui.button("", false,
                () -> activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        updatePermission(); form.addView(permissionButton);
        form.addView(ui.text("跨应用打开应用、点按、滑屏和快门需要在系统中启用「"
                + activity.getString(R.string.ring_control_label)
                + "」。只使用窗口位置和应用包名核对触控目标。", 14, Ui.MUTED, false));
        ui.gap(form, 8);
        listenerButton = ui.button("", false,
                () -> activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        form.addView(listenerButton);
        updatePermission();
        form.addView(ui.text("通知使用权仅用于读取当前音乐/视频会话的播放状态；未授权时降级为系统音频状态与前台应用判断。"
                + "系统会按需绑定通知监听服务，不需要额外后台常驻。",
                14, Ui.MUTED, false));
        ui.gap(form, 8);
        selfHealButton = ui.button("", false, this::showSelfHealInfo);
        form.addView(selfHealButton);
        updatePermission();
        form.addView(ui.text("无 root 保活：独立 :guard 守护进程 + 1×1 无障碍悬浮窗 + 前台服务心跳，"
                + "手势服务掉线时由守护进程自动拉起。系统关闭无障碍时，若已通过 ADB 授予安全设置权限可自动写回，"
                + "否则会通过通知提示手动重新开启。", 14, Ui.MUTED, false));
        GlassesMode.get(activity).addListener(glassesListener);
        glassesListening = true;
        updateGlassesStatus();
        ui.gap(form, 12);
        form.addView(ui.text("此页用于预览手势。关闭预览或切到目标应用后，再做手势即可执行绑定的动作。",
                14, Ui.MUTED, false));
        preview = ui.text("等待戒指手势…", 14, Ui.MUTED, false);
        form.addView(preview); ui.gap(form, 8);
        rows = ui.col(); form.addView(rows); renderRows();
        ScrollView scroll = new ScrollView(activity); scroll.addView(form);
        panel = new AlertDialog.Builder(activity).setTitle("手势与动作").setView(scroll)
                .setPositiveButton("关闭预览", null).show();
        panel.setOnDismissListener(dialog -> {
            if (generation == token) {
                ring.clearPendingGestures();
                stopGlassesListener();
                glassesStatus = null;
                listenerButton = null;
                selfHealButton = null;
            }
        });
        ring.readGestureMode(mode -> {
            if (!visible(token)) return;
            observed = mode;
            updateMode();
        });
    }

    private void updateGlassesStatus() {
        if (glassesStatus == null) return;
        GlassesMode g = GlassesMode.get(activity);
        MediaState.Kind media = MediaState.get(activity).musicKind(null);
        String scheme = g.active() ? "小米 AI 眼镜专属触控（双击拍照 / 三击录像 / 长按结束）"
                : (media == MediaState.Kind.PLAYING ? "日常手势 · 音乐播放路由" : "日常手势 · 滑屏 / 点屏路由");
        glassesStatus.setText("眼镜蓝牙：" + (g.bluetoothConnected() ? "已连接" : "未连接")
                + "\nXiaoLink 后台：" + g.xiaolinkLabel()
                + "\n当前方案：" + scheme);
    }

    void updatePermission() {
        if (permissionButton != null) permissionButton.setText(session.canControlOtherApps()
                ? "跨应用控制已开启 · 系统设置" : "开启跨应用控制");
        if (listenerButton != null) listenerButton.setText(MediaState.get(activity).hasNotificationAccess()
                ? "通知使用权已开启 · 系统设置" : "开启通知使用权（识别音乐播放）");
        if (selfHealButton != null) selfHealButton.setText(hasSecureSettings()
                ? "无障碍自愈已授权（ADB）· 查看说明" : "无障碍自愈授权方法（ADB，可选）");
    }

    private boolean hasSecureSettings() {
        return activity.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void showSelfHealInfo() {
        new AlertDialog.Builder(activity)
                .setTitle("无障碍自愈（非 root，可选）")
                .setMessage("本版本不包含任何 root 功能或脚本。\n\n"
                        + "xLeaptic 已通过独立 :guard 守护进程、1×1 无障碍悬浮窗和前台服务心跳尽量保持手势服务存活。\n\n"
                        + "Android 不允许普通应用自行重新启用无障碍服务。若系统或机型仍然关闭无障碍，"
                        + "在已授予 WRITE_SECURE_SETTINGS 权限时，守护进程才能自动写回设置并触发系统重新绑定。"
                        + "该权限不需要 root，只需在电脑开启 USB 调试后执行一次：\n\n"
                        + "adb shell pm grant io.github.xleaptic android.permission.WRITE_SECURE_SETTINGS\n\n"
                        + "未授权时仍可正常使用；无障碍被关闭后，守护进程会通过通知提示手动重新开启。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void updateMode() {
        boolean claimed = enabled(editing);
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
            if (!visible(token)) return;
            if (current == null) { observed = null; updateMode(); return; }
            boolean enabling = !preferences.contains(address + ".previous") && !enabled(address);
            int target;
            if (enabling) {
                preferences.edit().putInt(address + ".previous", current).apply();
                target = RingTouch.EVENT_MODE;
            } else {
                target = preferences.getInt(address + ".previous", current);
                // A different app may already have selected a new mode since our last read.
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
                if (visible(token)) {
                    observed = ok ? requested : null;
                    updateMode();
                    if (!ok) stateText.setText("戒指未确认切换。重新打开此页可读取状态并恢复。");
                }
            };
            if (current == requested) done.accept(true);
            else ring.writeGestureMode(requested, done);
        });
    }

    private void renderRows() {
        rows.removeAllViews();
        for (Gesture gesture : Gesture.values()) {
            Action selected = action(editing, gesture);
            String key = editing + "." + gesture;
            String value = selected.label;
            if (selected == Action.LAUNCH || selected == Action.BROADCAST
                    || selected == Action.SHUTTER || selected == Action.TAP)
                value = preferences.getString(key + ".label", value);
            Button row = ui.button(label(gesture) + "　·　" + value, false, () -> pickAction(gesture));
            rows.addView(row); ui.gap(rows, 4);
        }
    }
    private void pickAction(Gesture gesture) {
        Action[] values = Action.values();
        String[] options = new String[values.length];
        for (int i = 0; i < values.length; i++) options[i] = values[i].label;
        editor = new AlertDialog.Builder(activity).setTitle(label(gesture) + "执行的动作")
                .setSingleChoiceItems(options, action(editing, gesture).ordinal(), (dialog, i) -> {
                    dialog.dismiss();
                    if (values[i] == Action.LAUNCH || values[i] == Action.SHUTTER) pickApp(gesture, values[i]);
                    else if (values[i] == Action.TAP) pickPosition(gesture, Action.TAP, null, null);
                    else if (values[i] == Action.BROADCAST) pickAutomation(gesture);
                    else save(gesture, values[i], null, null);
                }).setNegativeButton("取消", null).show();
    }
    private void save(Gesture gesture, Action selected, String argument, String title) {
        save(gesture, selected, argument, title, null, null);
    }
    private void save(Gesture gesture, Action selected, String argument, String title, Integer x, Integer y) {
        String key = editing + "." + gesture;
        SharedPreferences.Editor change = preferences.edit().putString(key, selected.name())
                .putString(key + ".argument", argument).putString(key + ".label", title);
        if (x != null) change.putInt(key + ".x", x).putInt(key + ".y", y);
        else change.remove(key + ".x").remove(key + ".y");
        if (selected == Action.SHUTTER && argument != null && x != null && y != null) {
            change.putString("shutter.package", argument).putInt("shutter.x", x).putInt("shutter.y", y)
                    .putString("shutter.label", title);
        }
        change.apply();
        renderRows();
    }
    private void pickApp(Gesture gesture, Action selected) {
        boolean camera = selected == Action.SHUTTER;
        Intent intent = camera ? new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        PackageManager pm = activity.getPackageManager();
        Map<String, String> apps = new LinkedHashMap<>();
        pm.queryIntentActivities(intent, camera ? PackageManager.MATCH_DEFAULT_ONLY : 0).stream()
                .sorted(new ResolveInfo.DisplayNameComparator(pm)).forEachOrdered(app ->
                        apps.putIfAbsent(app.activityInfo.packageName, app.loadLabel(pm).toString()));
        if (apps.isEmpty()) {
            toast(camera ? "未找到支持系统拍照的相机应用" : "未找到可打开的应用");
            return;
        }
        String[] packages = apps.keySet().toArray(new String[0]);
        String[] names = apps.values().toArray(new String[0]);
        editor = new AlertDialog.Builder(activity).setTitle(camera ? "选择相机应用" : "选择要打开的应用")
                .setItems(names, (dialog, i) -> {
                    if (camera) pickPosition(gesture, selected, packages[i], names[i]);
                    else save(gesture, selected, packages[i], "打开 " + names[i]);
                })
                .setNegativeButton("取消", null).show();
    }

    private void pickPosition(Gesture gesture, Action selected, String cameraPackage, String cameraName) {
        String key = editing + "." + gesture;
        boolean sameTarget = action(editing, gesture) == selected
                && java.util.Objects.equals(cameraPackage, preferences.getString(key + ".argument", null));
        LinearLayout form = ui.col(); ui.pad(form, 20, 8);
        form.addView(ui.text("坐标从屏幕左上角起算。请填写 0–100 的整数，按实际使用的屏幕方向校准。"
                + (cameraPackage == null ? "" : "请先打开 " + cameraName + " 的拍照取景界面，再用戒指点按快门。"),
                14, Ui.MUTED, false));
        EditText x = coordinate(form, "横向位置（%）", sameTarget ? preferences.getInt(key + ".x", 50) : 50);
        EditText y = coordinate(form, "纵向位置（%）", sameTarget ? preferences.getInt(key + ".y", 50) : 50);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(cameraPackage == null ? "设置点按位置" : "设置快门位置").setView(form)
                .setPositiveButton("保存", null).setNegativeButton("取消", null).show();
        editor = dialog;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Integer horizontal = percent(x), vertical = percent(y);
            if (horizontal == null || vertical == null) return;
            String label = cameraPackage == null ? selected.label : "快门 · " + cameraName;
            save(gesture, selected, cameraPackage, label + "（" + horizontal + "%，" + vertical + "%）",
                    horizontal, vertical);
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
        LinearLayout form = ui.col(); ui.pad(form, 20, 8);
        form.addView(ui.text("接收应用监听 io.github.xleaptic.action.RING_GESTURE。字符串参数 gesture 为 "
                + gesture.name() + "。", 14, Ui.MUTED, false));
        EditText input = new EditText(activity);
        input.setSingleLine(); input.setHint("接收应用包名");
        String key = editing + "." + gesture;
        if (action(editing,gesture) == Action.BROADCAST) input.setText(preferences.getString(key + ".argument", ""));
        form.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("定向发送手势广播")
                .setView(form).setPositiveButton("保存", null).setNegativeButton("取消", null).show();
        editor = dialog;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String pkg = input.getText().toString().trim();
            if (!pkg.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")) {
                input.setError("请输入完整的 Android 包名"); return;
            }
            save(gesture, Action.BROADCAST, pkg, "通知 " + pkg); dialog.dismiss();
        });
    }

    boolean preview(String address, Gesture gesture) {
        if (panel != null && panel.isShowing() && editing.equals(address)) {
            preview.setText("刚刚识别到 " + label(gesture) + "　"
                    + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
            return true;
        }
        return false;
    }
}
