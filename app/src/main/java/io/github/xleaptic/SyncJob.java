package io.github.xleaptic;

import android.Manifest;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.pm.PackageManager;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Sample;

public final class SyncJob extends JobService {
    private static final long CAPTURE_TIMEOUT = TimeUnit.SECONDS.toMillis(160);
    private static final long EXPORT_WINDOW = TimeUnit.SECONDS.toMillis(90);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Integer, Run> runs = new HashMap<>();
    private SyncRuntime runtime;

    @Override public boolean onStartJob(JobParameters params) {
        runtime = SyncRuntime.get(this);
        String ring = params.getExtras().getString(SyncJobs.RING, "");
        Run run;
        if (params.getJobId() == SyncJobs.CAPTURE) {
            if (!runtime.settings.collects(ring)) return false;
            if (!SyncJobs.backgroundScheduleAllows(this, runtime.settings)) return false;
            SyncJobs.requestExports(this, runtime.settings, ring);
            if (Build.VERSION.SDK_INT >= 31
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                runtime.settings.status(ring, 0, "缺少蓝牙连接权限");
                return false;
            }
            run = new Capture(params, ring);
        } else {
            int target = params.getJobId() == SyncJobs.HEALTH ? RingStore.HEALTH : RingStore.INTERVALS;
            if (!runtime.settings.enabled(ring, target)) return false;
            run = new Delivery(params, ring, target);
        }
        runs.put(params.getJobId(), run);
        main.post(run::start);
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        Run run = runs.remove(params.getJobId());
        if (run == null) return false;
        run.stop();
        return run instanceof Delivery && ((Delivery) run).enabled();
    }

    @Override public void onDestroy() {
        for (Run run : runs.values()) run.stop();
        runs.clear();
        super.onDestroy();
    }

    private abstract class Run {
        final JobParameters params;
        final String ring;
        volatile boolean stopped;

        Run(JobParameters params, String ring) {
            this.params = params;
            this.ring = ring;
        }

        abstract void start();

        void stop() { stopped = true; }

        void finish(boolean retry) {
            main.post(() -> {
                if (runs.remove(params.getJobId(), this)) jobFinished(params, retry);
            });
        }
    }

    private final class Capture extends Run implements RingClient.Listener {
        private final Runnable timeout = () -> end("后台采集超时");
        private final Runnable preempt = () -> end("已让出连接给前台");
        private RingClient client;
        private boolean reading, completed, usingGestureConnection, usingEngine;
        private String stopping;
        private ZoneId zone = ZoneId.systemDefault();

        Capture(JobParameters params, String ring) { super(params, ring); }

        @Override void start() {
            if (stopped || completed) return;
            if (!runtime.settings.collects(ring)) {
                end("后台采集已关闭");
                return;
            }
            if (RingHandoff.isPaused(SyncJob.this, ring)) {
                end(RingHandoff.PAUSED_MESSAGE);
                return;
            }

            RingSession session = RingSession.get(SyncJob.this);
            main.postDelayed(timeout, CAPTURE_TIMEOUT);
            // Prefer same SyncEngine as foreground (reuse gesture GATT).
            if (session.captureViaEngine(ring, this::onEngineFinished)) {
                usingGestureConnection = true;
                usingEngine = true;
                reading = true;
                zone = ZoneId.systemDefault();
                return;
            }
            if (!BleSession.claimBackground(preempt)) {
                completed = true;
                runtime.settings.status(ring, 0, "正在使用戒指，将在以后重试");
                finish(false);
                return;
            }
            try {
                client = new RingClient(getApplicationContext(), this);
                client.connectInBackground(SyncJob.this, ring);
            } catch (RuntimeException e) {
                end("无法连接戒指（" + e.getClass().getSimpleName() + "）");
            }
        }

        /** SyncEngine terminal callback — samples already saved by RingSession. */
        private void onEngineFinished() {
            if (completed) return;
            completed = true;
            main.removeCallbacks(timeout);
            BleSession.releaseBackground(preempt);
            String outcome = stopping != null ? stopping
                    : RingSession.get(SyncJob.this).syncEngine().reason();
            boolean success = RingSession.get(SyncJob.this).syncEngine().state()
                    == SyncEngine.State.DONE;
            runtime.storage.execute(() -> {
                try {
                    if (success) runtime.settings.markCaptureComplete(ring);
                    runtime.settings.status(ring, 0,
                            (outcome == null || outcome.isEmpty() ? (success ? "后台同步完成" : "后台同步未完成") : outcome));
                    RingSession.get(SyncJob.this).refreshBatteryAfterBackgroundSync();
                } catch (RuntimeException e) {
                    runtime.settings.status(ring, 0, "无法更新采集状态（" + e.getClass().getSimpleName() + "）");
                }
                finish(false);
            });
        }

        @Override public void onState(RingClient.State state, String detail) {
            if (completed || usingEngine) return;
            if (state == RingClient.State.READY && !reading) {
                if (!runtime.settings.collects(ring)) {
                    end("后台采集已关闭");
                    return;
                }
                // Own short-lived client: same SyncPlanner window as SyncEngine (no daysToRead heuristic).
                reading = true;
                zone = ZoneId.systemDefault();
                boolean[] plan = RingSession.get(SyncJob.this).planForBackgroundCapture(ring);
                client.sync(plan, SyncPlanner.serialDays(plan), this::canContinue);
            } else if (state == RingClient.State.IDLE && !reading) {
                // When reading, the partial onSyncResult follows IDLE synchronously.
                complete(Collections.emptyList(), false, detail);
            }
        }

        private boolean canContinue() {
            return !stopped && stopping == null && runtime.settings.collects(ring);
        }

        @Override public void onDevice(RingClient.Discovery device) {}
        @Override public void onBattery(int percent) {
            RingSession.get(SyncJob.this).noteBattery(percent);
        }

        @Override public void onBattery(int percent, boolean charging) {
            RingSession.get(SyncJob.this).noteBatteryCharging(ring, percent, charging);
        }

        @Override public void onSyncResult(List<Sample> samples, boolean complete, String detail) {
            complete(samples, complete, detail);
        }

        @Override void stop() {
            super.stop();
            end("系统停止了后台采集");
        }

        private void end(String reason) {
            if (completed || stopping != null) return;
            stopping = reason;
            if (usingEngine) {
                // Let SyncEngine finish / publish so onEngineFinished runs once.
                RingSession.get(SyncJob.this).syncEngine().abortForUserAction();
                return;
            }
            if (usingGestureConnection) return; // Let the in-flight request finish before stopping the shared batch.
            if (client != null) client.close();
            if (!completed) complete(Collections.emptyList(), false, reason);
        }

        private void complete(List<Sample> samples, boolean success, String detail) {
            if (completed) return;
            completed = true;
            main.removeCallbacks(timeout);
            if (client != null) client.close();
            BleSession.releaseBackground(preempt);
            String outcome = stopping == null ? detail : stopping;
            runtime.storage.execute(() -> {
                try {
                    if (success || !samples.isEmpty()) runtime.save(SyncJob.this, ring, samples, zone, success);
                    RingSession.get(SyncJob.this).refreshBatteryAfterBackgroundSync();
                    if (success) runtime.settings.markCaptureComplete(ring);
                    runtime.settings.status(ring, 0, outcome + " · 已保存 " + samples.size() + " 条");
                } catch (RuntimeException e) {
                    runtime.settings.status(ring, 0, "无法保存采集数据（" + e.getClass().getSimpleName() + "）");
                }
                finish(false);
            });
        }
    }

    private final class Delivery extends Run {
        private final int target;
        private Future<?> task;

        Delivery(JobParameters params, String ring, int target) {
            super(params, ring);
            this.target = target;
        }

        boolean enabled() { return runtime.settings.enabled(ring, target); }
        private boolean allowed() { return !stopped && enabled(); }

        @Override void start() {
            if (!allowed()) {
                finish(false);
                return;
            }
            task = (target == RingStore.HEALTH ? runtime.health : runtime.network).submit(() -> {
                boolean retry = false;
                try {
                    if (allowed()) retry = target == RingStore.HEALTH ? deliverHealth() : deliverIntervals();
                } catch (RuntimeException e) {
                    status("后台导出失败（" + e.getClass().getSimpleName() + "）");
                    retry = true;
                }
                finish(retry && allowed());
            });
        }

        @Override void stop() {
            super.stop();
            if (task != null) task.cancel(true);
        }

        private void status(String message) {
            if (allowed()) runtime.settings.status(ring, target, message);
        }

        private boolean deliverHealth() {
            if (Build.VERSION.SDK_INT < 34 || !HealthExport.available(SyncJob.this)) {
                status("此设备未提供 Health Connect");
                return false;
            }
            return writeHealthDays();
        }

        private boolean writeHealthDays() {
            boolean anyGranted = false;
            for (String permission : HealthExport.permissions(null))
                if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) anyGranted = true;
            if (!anyGranted) {
                status("请在后台同步设置中授予 Health Connect 写入权限");
                return false;
            }
            int done = 0;
            String blocked = null;
            String after = "";
            long end = SystemClock.elapsedRealtime() + EXPORT_WINDOW;
            while (allowed()) {
                List<RingStore.Pending> page = runtime.db.pending(ring, target, after, 20);
                if (page.isEmpty()) break;
                for (RingStore.Pending pending : page) {
                    if (!allowed()) return false;
                    if (SystemClock.elapsedRealtime() >= end) return true;
                    after = pending.day.toString();
                    DayLog day = runtime.db.read(ring, pending.day);
                    HealthExport.Result result = HealthExport.write(SyncJob.this, ring, day,
                            runtime.db.nextHealthVersion(), pending.written, this::allowed);
                    switch (result.state) {
                        case DONE:
                            runtime.db.acknowledge(pending);
                            done++;
                            break;
                        case PARTIAL:
                            runtime.db.recordWritten(pending, result.written);
                            blocked = result.message;
                            break;
                        case RETRY:
                            status(result.message);
                            return true;
                        case STOPPED:
                            return false;
                        default:
                            blocked = result.message;
                    }
                }
            }
            if (blocked != null) status((done == 0 ? "" : "已处理 " + done + " 天；") + blocked);
            else if (done > 0) status("已处理 " + done + " 天的 Health Connect 记录");
            return false;
        }

        private boolean deliverIntervals() {
            String token = runtime.settings.keyToken(ring);
            if (token == null || runtime.settings.rejectedKey(ring)) {
                status("请在后台同步设置中填写有效的 Intervals.icu API key");
                return false;
            }
            String key;
            try {
                key = runtime.settings.apiKey(ring);
            } catch (GeneralSecurityException e) {
                status("无法读取保存的 API key，请重新填写");
                return false;
            }
            Network network = Build.VERSION.SDK_INT >= 28 ? params.getNetwork() : null;
            String after = "";
            int done = 0;
            String rejected = null;
            long end = SystemClock.elapsedRealtime() + EXPORT_WINDOW;
            while (allowed() && token.equals(runtime.settings.keyToken(ring))) {
                List<RingStore.Pending> page = runtime.db.pending(ring, target, after, 20);
                if (page.isEmpty()) break;
                for (RingStore.Pending pending : page) {
                    if (!allowed() || !token.equals(runtime.settings.keyToken(ring))) return false;
                    if (SystemClock.elapsedRealtime() >= end) return true;
                    after = pending.day.toString();
                    try {
                        JSONObject values = runtime.db.wellness(ring, pending.day);
                        if (values.length() > 0) {
                            if (!allowed() || !token.equals(runtime.settings.keyToken(ring))) return false;
                            Intervals.upload(values, key, network);
                            done++;
                        }
                        if (!allowed() || !token.equals(runtime.settings.keyToken(ring))) return false;
                        runtime.db.acknowledge(pending);
                    } catch (Intervals.HttpStatusException e) {
                        if (!token.equals(runtime.settings.keyToken(ring))) return false;
                        if (e.status == 401 || e.status == 403) {
                            runtime.settings.rejectKey(ring, token);
                            status("Intervals.icu 拒绝 API key（HTTP " + e.status + "），请重新填写");
                            return false;
                        }
                        String error = "Intervals.icu 返回 HTTP " + e.status;
                        if (e.status == 408 || e.status == 429 || e.status >= 500) {
                            status(error + "，记录等待重试");
                            return true;
                        }
                        rejected = pending.day + " · " + error;
                    } catch (IOException e) {
                        status("无法连接 Intervals.icu，记录等待重试");
                        return true;
                    } catch (JSONException e) {
                        rejected = pending.day + " · 无法生成日汇总";
                    }
                }
            }
            if (rejected != null) status(rejected + "，保留待发送记录");
            else if (done > 0) status("已上传 " + done + " 天的 Intervals.icu 汇总");
            return false;
        }
    }
}
