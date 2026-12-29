package io.github.xleaptic;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 单个方案的适用 App 选择子页：搜索、勾选/取消、恢复默认。 */
public final class SchemeScopeAppsActivity extends Activity {
    static final String EXTRA_SCENE = "scene";

    private static final class Holder {
        final TextView label, pkg;
        final ThemedSwitch toggle;
        Holder(TextView label, TextView pkg, ThemedSwitch toggle) {
            this.label = label; this.pkg = pkg; this.toggle = toggle;
        }
    }

    private final List<InstalledApps.Entry> all = new ArrayList<>();
    private final List<InstalledApps.Entry> filtered = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private Ui ui;
    private GestureSchemes.Scene scene;
    private AppAdapter adapter;
    private TextView count;
    private String query = "";
    private boolean resetDraft;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ThemeEngine.apply(this);
        ui = new Ui(this);
        scene = parseScene(getIntent() == null ? null : getIntent().getStringExtra(EXTRA_SCENE));
        LinearLayout root = ui.col();
        root.setBackgroundColor(Ui.BG);
        GlassBackground.applyPageBackground(root, this);
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        LinearLayout heading = ui.row();
        ui.pad(heading, 20, 12);
        TextView back = ui.text("‹  方案作用域", 14, Ui.PRIMARY, true);
        ui.pad(back, 0, 8);
        back.setOnClickListener(v -> finish());
        heading.addView(back);
        ui.gap(heading, 10);
        TextView title = ui.text(scene.label + "作用域", 22, Ui.TEXT, true);
        ui.flex(heading, title);
        root.addView(heading);

        LinearLayout body = ui.col();
        ui.pad(body, 16, 4);
        String description;
        if (scene == GestureSchemes.Scene.DESKTOP) {
            description = "默认仅系统桌面；可额外加入其他 App，在没有音乐会话（播放或暂停）时使用桌面方案。系统桌面始终使用桌面方案。";
        } else {
            description = "勾选后，这些 App 在前台时自动使用「" + scene.label + "」；未自定义时沿用内置识别名单。保存后立即生效。";
        }
        body.addView(ui.text(description, 13, Ui.TEXT2, false));
        ui.gap(body, 8);
        EditText search = new EditText(this);
        search.setHint("搜索应用名称或包名");
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.TEXT2);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setTextSize(15);
        body.addView(search);
        ui.gap(body, 4);
        count = ui.text("", 12, Ui.TEXT2, false);
        body.addView(count);
        ui.gap(body, 4);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(ui.dp(6));
        list.setClipToPadding(false);
        list.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(8));
        body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        Button reset = ui.button("恢复默认名单（确认后生效）", false, this::resetDefault);
        body.addView(reset);
        ui.gap(body, 8);
        LinearLayout actions = ui.row();
        Button cancel = ui.button("取消", false, this::finish);
        ui.flex(actions, cancel);
        ui.gap(actions, 8);
        Button confirm = ui.button("确认", true, this::saveAndFinish);
        ui.flex(actions, confirm);
        body.addView(actions);
        ui.gap(body, 8);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        all.addAll(InstalledApps.forScope(this, scene));
        selected.addAll(SchemeScope.effectiveForUi(this, scene, all));
        adapter = new AppAdapter();
        list.setAdapter(adapter);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s == null ? "" : s.toString();
                applyFilter();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        applyFilter();
    }

    private GestureSchemes.Scene parseScene(String raw) {
        if (raw != null) {
            try { return GestureSchemes.Scene.valueOf(raw); } catch (IllegalArgumentException ignored) {}
        }
        return GestureSchemes.Scene.MUSIC;
    }

    private void applyFilter() {
        filtered.clear();
        String q = query.trim().toLowerCase(Locale.ROOT);
        for (InstalledApps.Entry entry : all) {
            if (q.isEmpty() || entry.label.toLowerCase(Locale.ROOT).contains(q)
                    || entry.pkg.toLowerCase(Locale.ROOT).contains(q)) filtered.add(entry);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        updateCount();
    }

    private void updateCount() {
        if (count == null) return;
        if (filtered.isEmpty()) {
            count.setText(all.isEmpty() ? "未找到已安装应用，请检查应用列表访问授权" : "未找到匹配应用，请更换关键词");
            return;
        }
        count.setText("已选 " + selected.size() + " 个（点击应用高亮，点击底部「确认」保存）· 列表显示 " + filtered.size() + " 个 · 共 " + all.size() + " 个应用");
    }

    private void toggle(InstalledApps.Entry entry) {
        String pkg = entry.pkg.toLowerCase(Locale.ROOT);
        resetDraft = false;
        if (selected.contains(pkg)) selected.remove(pkg);
        else selected.add(pkg);
        if (adapter != null) adapter.notifyDataSetChanged();
        updateCount();
    }

    private void saveAndFinish() {
        if (resetDraft) SchemeScope.reset(this, scene);
        else SchemeScope.set(this, scene, selected);
        android.widget.Toast.makeText(this, "已保存方案作用域名单", android.widget.Toast.LENGTH_SHORT).show();
        finish();
    }

    private void resetDefault() {
        resetDraft = true;
        selected.clear();
        selected.addAll(SchemeScope.defaultMatches(this, scene, all));
        if (adapter != null) adapter.notifyDataSetChanged();
        updateCount();
        android.widget.Toast.makeText(this, "已恢复默认名单，点击「确认」保存", android.widget.Toast.LENGTH_SHORT).show();
    }

    private final class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return filtered.size(); }
        @Override public Object getItem(int position) { return filtered.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            Holder holder;
            if (convertView == null) {
                row = ui.row();
                ui.pad(row, 12, 8);
                row.setBackground(ui.shape(Ui.CARD, 12));
                row.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                LinearLayout texts = ui.col();
                TextView label = ui.text("", 15, Ui.TEXT, false);
                TextView pkg = ui.text("", 12, Ui.TEXT2, false);
                texts.addView(label);
                texts.addView(pkg);
                ui.flex(row, texts);
                ThemedSwitch toggle = new ThemedSwitch(SchemeScopeAppsActivity.this);
                toggle.setClickable(false);
                toggle.setFocusable(false);
                row.addView(toggle);
                holder = new Holder(label, pkg, toggle);
                row.setTag(holder);
            } else {
                row = (LinearLayout) convertView;
                holder = (Holder) row.getTag();
            }
            InstalledApps.Entry entry = filtered.get(position);
            boolean checked = selected.contains(entry.pkg.toLowerCase(Locale.ROOT));
            holder.label.setText(entry.label);
            holder.pkg.setText(entry.pkg);
            holder.label.setTextColor(checked ? Ui.ON_PRIMARY_CONTAINER : Ui.TEXT);
            holder.pkg.setTextColor(checked ? Ui.ON_PRIMARY_CONTAINER : Ui.TEXT2);
            holder.toggle.setChecked(checked);
            row.setBackground(ui.shape(checked ? Ui.PRIMARY_CONTAINER : Ui.CARD, 12));
            row.setOnClickListener(v -> toggle(entry));
            return row;
        }
    }
}