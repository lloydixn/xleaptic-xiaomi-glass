package io.github.xleaptic;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;

/**
 * Shell activity with three bottom-navigation tabs: 健康 (default) / 手势 / 我的.
 * v0.5: two nav dialects — Apple floating glass capsule vs Miuix full-width bottom bar —
 * both driven by the runtime theme (style / mode / palette) resolved by {@link ThemeEngine}.
 * Each tab keeps its own ScrollView and state; switching tabs never rebuilds the connection.
 */
public final class MainActivity extends Activity {
    private static final int TAB_HEALTH = 0, TAB_GESTURE = 1, TAB_MY = 2;
    private static final String[] TAB_GLYPHS = {"heart", "gesture", "person"};
    private Ui ui;
    private RingSession session;
    private RingClient client;
    private SyncRuntime runtime;
    private SharedPreferences prefs;
    private HealthPage healthPage;
    private GesturePage gesturePage;
    private MyPage myPage;
    private final MainTab[] pages = new MainTab[3];
    private final ScrollView[] scrolls = new ScrollView[3];
    private FrameLayout stack;
    private BottomNavView nav;
    private BlurBackdropView blur;
    private TextView pageTitle;
    private int tab = TAB_HEALTH;
    private RingClient.State lastState = RingClient.State.IDLE;
    private boolean closing, resumed, visible;
    private String shownScheme = UiScheme.MAIN;
    private String shownGlass = "";

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ThemeEngine.apply(this);
        prefs = getSharedPreferences("device", MODE_PRIVATE);
        RecentsPreference.apply(this);
        runtime = SyncRuntime.get(this);
        ui = new Ui(this);
        session = RingSession.get(this);
        client = session.client;
        // T40: 进程冷启动时补排夜间边界闹钟，并按当前是否在窗口内挂起/恢复保活与自动同步。
        SyncScheduleAlarms.scheduleNext(this);
        NightPowerSaving.apply(this);

        healthPage = new HealthPage(this, ui, session, runtime.db, this::ringKey);
        gesturePage = new GesturePage(this, session, this::ringKey, () -> session.state() == RingClient.State.READY);
        myPage = new MyPage(this, ui, session);
        pages[TAB_HEALTH] = healthPage;
        pages[TAB_GESTURE] = gesturePage;
        pages[TAB_MY] = myPage;

        if (saved != null) {
            tab = Math.max(TAB_HEALTH, Math.min(TAB_MY, saved.getInt("tab", TAB_HEALTH)));
            myPage.restoreState(saved);
        }

        LinearLayout root = ui.col();
        root.setBackgroundColor(Ui.BG);
        android.graphics.drawable.Drawable glass = GlassBackground.drawable(this);
        if (glass != null) root.setBackground(glass);
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }

        stack = new FrameLayout(this);
        int headerHeightDp = ui.APPLE ? 64 : 60;
        int headerPx = ui.dp(headerHeightDp);
        for (int i = 0; i < pages.length; i++) {
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setClipToPadding(false);
            scroll.setPadding(0, headerPx, 0, 0);
            scroll.addView(pages[i].view());
            scroll.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
                if (blur != null && pages != null && scrolls != null) blur.invalidate();
            });
            scrolls[i] = scroll;
            stack.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        }
        // T12 顶栏模糊：内容延伸到标题下方，标题栏叠在内容上层，背景实时取内容顶部做轻量模糊。
        FrameLayout contentArea = new FrameLayout(this);
        contentArea.addView(stack, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout header = new FrameLayout(this);
        header.setClickable(false);
        header.setFocusable(false);
        blur = new BlurBackdropView(this, stack);
        header.addView(blur, new FrameLayout.LayoutParams(-1, -1));
        pageTitle = ui.text(titleOf(tab), ui.APPLE ? 30 : 28, Ui.TEXT, true);
        pageTitle.setGravity(Gravity.CENTER_VERTICAL);
        pageTitle.setSingleLine(true);
        pageTitle.setPadding(ui.dp(20), 0, ui.dp(20), 0);
        header.addView(pageTitle, new FrameLayout.LayoutParams(-1, -1));
        contentArea.addView(header, new FrameLayout.LayoutParams(-1, headerPx));
        root.addView(contentArea, new LinearLayout.LayoutParams(-1, 0, 1));

        nav = buildNav();
        root.addView(nav);
        setContentView(root);

        session.syncEngine().restore(session.address());
        session.syncEngine().setListener(() -> {
            if (closing) return;
            healthPage.refreshSync();
            if (myPage.isVisible()) myPage.refreshSync();
            if (gesturePage.isVisible()) gesturePage.onEngineChanged();
            contentChanged();
        });
        applyTab();
        pages[tab].onShown();
        applyGestureAppearance();
        shownScheme = UiScheme.get(this);
        shownGlass = GlassBackground.enabled(this) + ":" + GlassBackground.blurStrength(this) + ":" + GlassBackground.imageFile(this).lastModified();
        session.attach(this);
    }

    /** 内容顶部变化时刷新顶栏模糊底图（滚动、切页、同步刷新均调用）。 */
    void contentChanged() {
        if (blur != null) blur.postInvalidateOnAnimation();
    }

    /** Bottom navigation: Apple = floating glass capsule; Miuix = full-width attached bar. */
    private BottomNavView buildNav() {
        String[] titles = {titleOf(0), titleOf(1), titleOf(2)};
        return new BottomNavView(this, ui, titles, TAB_GLYPHS, tab, this::select);
    }

    private String ringKey() {
        String address = session.address();
        return address == null ? "" : address;
    }

    private String titleOf(int index) {
        if (index == TAB_GESTURE) return getString(R.string.page_gesture);
        if (index == TAB_MY) return getString(R.string.page_my);
        return getString(R.string.page_health);
    }

    private void select(int index) {
        if (closing || index == tab) return;
        pages[tab].onHidden();
        tab = index;
        applyTab();
        pages[tab].onShown();
        applyGestureAppearance();
    }

    private void applyTab() {
        for (int i = 0; i < pages.length; i++) {
            scrolls[i].setVisibility(i == tab ? View.VISIBLE : View.GONE);
        }
        nav.setSelected(tab, true);
        pageTitle.setText(titleOf(tab));
        if (blur != null) blur.invalidate();
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        SyncJobs.reconcile(this, runtime.settings);
        String ring = ringKey();
        SyncJobs.requestExports(this, runtime.settings, ring);
        if (!ring.isEmpty() && session.state() == RingClient.State.IDLE && !myPage.isAwaitingBluetoothResult()
                && !RingHandoff.isPaused(this, ring)) {
            myPage.reconnect(ring);
        }
        healthPage.onForeground();
        if (myPage.isVisible()) myPage.render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (ThemeEngine.ensure(this)) return;
        if (!shownScheme.equals(UiScheme.get(this))) { recreate(); return; }
        String glassNow = GlassBackground.enabled(this) + ":" + GlassBackground.blurStrength(this) + ":" + GlassBackground.imageFile(this).lastModified();
        if (!shownGlass.equals(glassNow)) { recreate(); return; }
        if (!closing && !ringKey().isEmpty()) session.syncEngine().autoSyncOnResume(ringKey());
        resumed = true;
        RecentsPreference.apply(this);
        updateGesturePermission();
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override protected void onStop() {
        visible = false;
        session.releaseIdleConnection();
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        myPage.saveState(out);
    }

    @Override protected void onDestroy() {
        closing = true;
        session.syncEngine().setListener(null);
        gesturePage.close();
        myPage.close();
        healthPage.close();
        session.detach(this);
        super.onDestroy();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        myPage.onActivityResult(request, result, data);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        myPage.onRequestPermissionsResult(request, permissions, grants);
    }

    // ---- callbacks used by RingSession / pages ----

    void onDevice(RingClient.Discovery device) { myPage.onDevice(device); }

    void onBattery(int percent) {
        if (!closing && myPage.isVisible()) myPage.render();
    }

    void onState(RingClient.State next, String detail) {
        if (closing) return;
        boolean becameReady = next == RingClient.State.READY && lastState == RingClient.State.CONNECTING;
        lastState = next;
        healthPage.refreshSync();
        if (becameReady) healthPage.onRingChanged();
        if (next == RingClient.State.SYNCING) {
            if (myPage.isVisible()) myPage.refreshSync();
        } else if (myPage.isVisible()) {
            myPage.render();
        }
        gesturePage.onRingState(next, detail);
        applyGestureAppearance();
    }

    void onSyncSaved(String detail) {
        if (closing) return;
        healthPage.onSyncSaved();
        if (myPage.isVisible()) myPage.refreshSync();
    }

    void onSyncSaveError(Exception e) {
        if (!closing) toast("保存戒指数据失败 · " + e.getMessage());
    }

    boolean isVisible() { return visible; }

    boolean handlesForegroundGestures() { return resumed && !isFinishing(); }

    boolean previewGesture(String ring, Gesture gesture) { return gesturePage.preview(ring, gesture); }

    void updateGesturePermission() {
        if (!closing && gesturePage.isVisible()) gesturePage.refreshStatus();
        applyGestureAppearance();
    }

    void updateRelayStatus() {
        if (!closing) myPage.updateRelayStatus();
    }

    // ---- page navigation helpers ----

    void openMyTab() { select(TAB_MY); }

    void openMyDataExport() {
        select(TAB_MY);
        myPage.scrollToDataExport();
    }

    void toast(String message) {
        if (!isFinishing()) Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void applyGestureAppearance() {
        if (gesturePage == null) return;
        View root = gesturePage.view();
        if (root == null) return;
        root.post(() -> GestureSchemeAppearance.apply(this, gesturePage.view()));
    }
}
