package io.github.xleaptic;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import io.github.xleaptic.ble.RingClient;

/**
 * Single scheduler for "ring -> phone" health sync (M0 minimal version).
 *
 * Foreground auto sync runs at most once per foreground stay (entering the app); READY only
 * triggers it while the app is foreground. Manual sync is never gated.
 * Background capture ({@link #backgroundCapture}) uses the same SyncPlanner window and
 * single-flight rules, bypassing the foreground-only gate — SyncJob is only a trigger.
 * Runs are single-flight with one merged pending rerun; ring operations preempt through
 * {@link #abortForUserAction()}. All state transitions happen on the main thread.
 */
final class SyncEngine {
    enum State { IDLE, SYNCING, DONE, FAILED, SKIPPED }
    enum Mode { AUTO, MANUAL, BACKFILL }

    interface Listener { void onSyncChanged(); }

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter MM_DD_HH_MM = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private final Context app;
    private final SyncRuntime runtime;
    private final RingClient client;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SyncPlanner.Flight flight = new SyncPlanner.Flight();
    private final SyncPlanner.ForegroundGate foregroundGate = new SyncPlanner.ForegroundGate();

    private Listener listener;
    private String ring = "";
    private State state = State.IDLE;
    private String reason = "";
    private long stateAt;
    private int step, total;

    private Mode mode;
    private Mode pendingMode;
    private Mode deferredMode;
    private boolean resumeAfterUserAction;
    private boolean inAbort;
    private long generation;
    private long activeBatch = -1;
    private boolean[] currentPlan;
    private LocalDate planToday;
    /** Optional completion callback for {@link #backgroundCapture}; cleared on terminal publish. */
    private Runnable backgroundComplete;

    SyncEngine(Context context, SyncRuntime runtime, RingClient client) {
        this.app = context.getApplicationContext();
        this.runtime = runtime;
        this.client = client;
        Context app = this.app;
        this.prefs = app.getSharedPreferences("sync_state", Context.MODE_PRIVATE);
        if (app instanceof Application) {
            ((Application) app).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                private int started;

                private void updateForeground() {
                    foregroundGate.updateVisibility(started > 0, RecentsPreference.isHidden(app));
                }

                @Override public void onActivityStarted(Activity activity) {
                    started++;
                    updateForeground();
                }

                @Override public void onActivityStopped(Activity activity) {
                    if (started > 0) started--;
                    updateForeground();
                }

                @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}
                @Override public void onActivityResumed(Activity activity) {}
                @Override public void onActivityPaused(Activity activity) {}
                @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}
                @Override public void onActivityDestroyed(Activity activity) {}
            });
        }
    }

    void setListener(Listener listener) { this.listener = listener; }

    /** Restores the persisted status for the last known ring after process start. */
    void restore(String address) {
        bind(address);
    }

    boolean syncing() { return flight.running(); }
    State state() { return state; }
    String reason() { return reason; }
    long stateAt() { return stateAt; }
    int step() { return step; }
    int total() { return total; }
    boolean resumeAfterUserAction() { return resumeAfterUserAction; }
    boolean inAbort() { return inAbort; }

    long lastAutoSync(String address) { return prefs.getLong("last_auto." + address, 0); }

    /** 最近成功保存与最近一次前台自动尝试中较晚者，用于 30 分钟窗口。 */
    private boolean foregroundAutoIntervalDue(String address) {
        long lastSaved = runtime.settings.lastSync(address);
        long lastAttempt = prefs.getLong("last_auto_attempt." + address, 0);
        long last = Math.max(lastSaved, lastAttempt);
        return SyncPlanner.foregroundAutoDue(last, System.currentTimeMillis());
    }

    private void noteForegroundAutoAttempt(String address) {
        prefs.edit().putLong("last_auto_attempt." + address, System.currentTimeMillis()).apply();
    }
    long lastFullSync(String address) { return prefs.getLong("last_full." + address, 0); }

    // ---- triggers ----

    /**
     * Called when a connection reaches READY (CONNECTING -> READY).
     * Foreground: consumes the single auto attempt of this foreground stay if the ring is ready.
     * Background (including hidden-recents-card): keeps the connection/gestures only; never syncs
     * health data and never consumes the next foreground attempt.
     */
    void onReady(String address) {
        if (address == null || address.isEmpty()) return;
        bind(address);
        if (flight.running()) return;
        // 夜间省电：不跑前台自动同步，也不消耗本次前台自动名额。
        if (!NightPowerSaving.allowAutoSync(new SyncScheduleSettings(app), System.currentTimeMillis())) return;
        if (!foregroundAutoIntervalDue(address)) return;
        if (!foregroundGate.tryAuto(true)) return;
        noteForegroundAutoAttempt(address);
        trigger(Mode.AUTO);
    }

    /**
     * T14 foreground auto sync: called from MainActivity.onResume and HealthPage.onShown.
     * Runs at most once per foreground stay; success/failure both suppress re-triggers until the
     * next app open. If the ring is not READY yet the attempt is not consumed, so a later READY
     * during the same foreground stay can run it once. Manual sync stays unrestricted.
     */
    boolean autoSyncOnResume(String address) {
        if (address == null || address.isEmpty()) return false;
        bind(address);
        if (flight.running() || !client.isReady()) return false;
        // 夜间省电：跳过前台自动同步；手动同步仍走 manualSync。
        if (!NightPowerSaving.allowAutoSync(new SyncScheduleSettings(app), System.currentTimeMillis())) return false;
        if (!foregroundAutoIntervalDue(address)) return false;
        if (!foregroundGate.tryAuto(true)) return false;
        noteForegroundAutoAttempt(address);
        trigger(Mode.AUTO);
        return true;
    }

    /** 立即同步：bypasses the interval gate; merges into one pending rerun while syncing. */
    void manualSync(String address) {
        if (address == null || address.isEmpty()) return;
        bind(address);
        trigger(Mode.MANUAL);
    }

    /** 补拉最近 7 天：forces the full seven-day window. */
    void backfill(String address) {
        if (address == null || address.isEmpty()) return;
        bind(address);
        trigger(Mode.BACKFILL);
    }

    /**
     * Background hourly capture (SyncJob trigger): same AUTO plan / single-flight as foreground,
     * but does not consume the foreground-stay auto gate or interval.
     * {@code onComplete} runs once on the main thread when this capture's terminal state is published
     * (DONE / FAILED / SKIPPED), including when it merged into an in-flight run.
     */
    void backgroundCapture(String address, Runnable onComplete) {
        if (address == null || address.isEmpty()) {
            if (onComplete != null) main.post(onComplete);
            return;
        }
        bind(address);
        backgroundComplete = onComplete;
        if (!client.isReady()) {
            publish(State.FAILED, "戒指未就绪", System.currentTimeMillis());
            return;
        }
        if (!flight.request()) {
            pendingMode = merge(pendingMode, Mode.AUTO);
            return;
        }
        start(Mode.AUTO);
    }

    /** Package helper: same day window SyncJob used to invent via daysToRead(). */
    boolean[] planForCapture(String address) {
        if (address == null || address.isEmpty()) return SyncPlanner.fullWindow();
        bind(address);
        return computePlan(address, Mode.AUTO);
    }

    /**
     * Aborts a running sync because the user started a ring operation (gesture mode switch,
     * measurement, alarm or monitoring tools). Collected samples are kept and saved as partial.
     */
    void abortForUserAction() {
        if (!flight.running()) return;
        boolean queued = flight.abort();
        Mode pending = pendingMode;
        pendingMode = null;
        Mode aborted = mode;
        mode = null;
        deferredMode = pending != null ? pending : aborted == Mode.BACKFILL ? Mode.BACKFILL : Mode.MANUAL;
        resumeAfterUserAction = queued || pending != null || aborted == Mode.MANUAL || aborted == Mode.BACKFILL;
        generation++;
        activeBatch = -1;
        step = 0;
        total = 0;
        publish(State.SKIPPED, "同步已中止（让位给用户操作）", System.currentTimeMillis());
        inAbort = true;
        try {
            client.abortSync();
        } finally {
            inAbort = false;
        }
    }

    /** Called when the user action that preempted the sync has finished. */
    void onUserActionFinished() {
        if (!resumeAfterUserAction || flight.running() || ring.isEmpty() || !client.isReady()) {
            resumeAfterUserAction = false;
            deferredMode = null;
            return;
        }
        resumeAfterUserAction = false;
        Mode next = deferredMode != null ? deferredMode : Mode.MANUAL;
        deferredMode = null;
        if (flight.request()) start(next);
    }

    void onDisconnected(String address) {
        if (address == null || address.isEmpty() || !address.equals(ring) || !flight.running()) return;
        flight.abort();
        pendingMode = null;
        deferredMode = null;
        resumeAfterUserAction = false;
        mode = null;
        generation++;
        activeBatch = -1;
        step = 0;
        total = 0;
        publish(State.FAILED, "连接已断开", System.currentTimeMillis());
    }

    // ---- execution ----

    private void trigger(Mode requested) {
        if (requested != Mode.AUTO) foregroundGate.noteExplicitSync();
        if (!flight.request()) {
            pendingMode = merge(pendingMode, requested);
            return;
        }
        start(requested);
    }

    private static Mode merge(Mode pending, Mode requested) {
        if (pending == null) return requested;
        if (pending == Mode.BACKFILL || requested == Mode.BACKFILL) return Mode.BACKFILL;
        if (pending == Mode.MANUAL || requested == Mode.MANUAL) return Mode.MANUAL;
        return Mode.AUTO;
    }

    private void start(Mode next) {
        mode = next;
        pendingMode = null;
        deferredMode = null;
        resumeAfterUserAction = false;
        step = 0;
        total = 0;
        long token = ++generation;
        String target = ring;
        publish(State.SYNCING, "", System.currentTimeMillis());
        runtime.storage.execute(() -> {
            boolean[] plan = computePlan(target, next);
            main.post(() -> begin(token, target, next, plan));
        });
    }

    private boolean[] computePlan(String target, Mode next) {
        if (next == Mode.BACKFILL) return SyncPlanner.fullWindow();
        LocalDate today = LocalDate.now();
        boolean[] has = new boolean[SyncPlanner.WINDOW_DAYS];
        long[] backfill = new long[SyncPlanner.WINDOW_DAYS];
        for (int offset = 1; offset < SyncPlanner.WINDOW_DAYS; offset++) {
            LocalDate day = today.minusDays(offset);
            has[offset] = runtime.db.hasSamples(target, day);
            backfill[offset] = prefs.getLong("backfill." + target + "." + day, 0);
        }
        return SyncPlanner.plan(has, backfill, System.currentTimeMillis());
    }

    private void begin(long token, String target, Mode next, boolean[] plan) {
        if (token != generation || !flight.running() || !target.equals(ring)) return;
        if (!client.isReady()) {
            finishWithoutRun("戒指未就绪");
            return;
        }
        planToday = LocalDate.now();
        currentPlan = plan;
        client.sync(plan, SyncPlanner.serialDays(plan), () -> token == generation);
        activeBatch = client.lastBatchId();
    }

    private void finishWithoutRun(String message) {
        mode = null;
        step = 0;
        total = 0;
        publish(State.FAILED, message, System.currentTimeMillis());
        if (flight.complete()) {
            Mode next = pendingMode;
            pendingMode = null;
            if (next != null) start(next);
            else flight.reset();
        }
    }

    /** Progress callback from RingClient (SYNCING state per request). Main thread. */
    void onProgress(String label, int done, int count) {
        if (!flight.running() || state != State.SYNCING) return;
        step = Math.max(0, Math.min(done, count));
        total = Math.max(0, count);
        reason = label == null ? "" : label;
        persist();
        notifyListener();
    }

    /** Result of the RingClient batch that SyncEngine started. Main thread. */
    void onSyncResult(String address, long batchId, boolean complete, String message) {
        if (batchId < 0 || batchId != activeBatch) return;
        activeBatch = -1;
        boolean wasRunning = flight.running();
        long now = System.currentTimeMillis();
        Mode finishedMode = mode;
        boolean[] finishedPlan = currentPlan;
        LocalDate finishedToday = planToday;
        step = 0;
        total = 0;
        if (complete) {
            SharedPreferences.Editor edit = prefs.edit();
            edit.putLong("last_auto." + ring, now);
            if (finishedMode == Mode.BACKFILL || SyncPlanner.allPlanned(finishedPlan)) edit.putLong("last_full." + ring, now);
            if (finishedPlan != null && finishedToday != null) {
                for (int offset = 0; offset < finishedPlan.length; offset++) {
                    if (finishedPlan[offset]) edit.putLong("backfill." + ring + "." + finishedToday.minusDays(offset), now);
                }
            }
            edit.apply();
            publish(State.DONE, "", now);
        } else {
            publish(State.FAILED, message == null || message.isEmpty() ? "同步未完成" : message, now);
        }
        mode = null;
        if (!wasRunning) return;
        if (flight.complete()) {
            Mode next = pendingMode;
            pendingMode = null;
            if (next != null) start(next);
            else flight.reset();
        }
    }

    // ---- status ----

    String statusLine() {
        if (ring.isEmpty()) return "尚未连接戒指";
        switch (state) {
            case SYNCING:
                return "同步中…" + (total > 0 ? " " + Math.min(step + 1, total) + "/" + total : "")
                        + (reason.isEmpty() ? "" : " · " + reason);
            case DONE:
                return "已同步 " + stamp(stateAt);
            case FAILED:
                return "同步失败 · 点击重试" + (reason.isEmpty() ? "" : " · " + reason);
            case SKIPPED:
                return "已跳过 · " + reason;
            default:
                return reason.isEmpty() ? "尚未同步" : reason;
        }
    }

    /** Secondary line for the status bar; empty when there is nothing to add. */
    String statusDetail() {
        if (state == State.SYNCING || state == State.IDLE) return "";
        if (state == State.DONE) return "今天与近期缺口已更新";
        return reason;
    }

    static String stamp(long at) {
        if (at <= 0) return "";
        ZoneId zone = ZoneId.systemDefault();
        Instant instant = Instant.ofEpochMilli(at);
        boolean sameDay = instant.atZone(zone).toLocalDate().equals(LocalDate.now(zone));
        return instant.atZone(zone).format(sameDay ? HH_MM : MM_DD_HH_MM);
    }

    private void publish(State next, String why, long at) {
        state = next;
        reason = why == null ? "" : why;
        stateAt = at;
        persist();
        notifyListener();
        if (next != State.SYNCING && backgroundComplete != null) {
            Runnable done = backgroundComplete;
            backgroundComplete = null;
            done.run();
        }
    }

    private void persist() {
        if (ring.isEmpty()) return;
        prefs.edit()
                .putString("state." + ring, state.name())
                .putLong("state." + ring + ".at", stateAt)
                .putString("state." + ring + ".reason", reason)
                .putInt("state." + ring + ".step", step)
                .putInt("state." + ring + ".total", total)
                .apply();
    }

    private void skip(String why, long at) {
        step = 0;
        total = 0;
        publish(State.SKIPPED, why, at);
    }

    private void bind(String next) {
        if (next == null || next.equals(ring)) return;
        ring = next;
        state = parseState(prefs.getString("state." + ring, State.IDLE.name()));
        reason = prefs.getString("state." + ring + ".reason", "");
        stateAt = prefs.getLong("state." + ring + ".at", 0);
        step = prefs.getInt("state." + ring + ".step", 0);
        total = prefs.getInt("state." + ring + ".total", 0);
        if (state == State.SYNCING) {
            state = State.IDLE;
            reason = "上次同步未完成";
            stateAt = stateAt == 0 ? System.currentTimeMillis() : stateAt;
            persist();
        }
        flight.reset();
        mode = null;
        pendingMode = null;
        deferredMode = null;
        resumeAfterUserAction = false;
        activeBatch = -1;
        currentPlan = null;
        planToday = null;
        generation++;
    }

    private static State parseState(String raw) {
        try {
            return State.valueOf(raw);
        } catch (RuntimeException e) {
            return State.IDLE;
        }
    }

    private void notifyListener() {
        if (listener != null) listener.onSyncChanged();
    }
}