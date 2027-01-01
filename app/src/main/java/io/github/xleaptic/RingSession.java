package io.github.xleaptic;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import java.time.ZoneId;
import java.util.List;
import java.util.function.BooleanSupplier;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.Sample;

/** One phone-side GATT session for the device page and the system-bound gesture service. */
final class RingSession implements RingClient.Listener {
    @SuppressLint("StaticFieldLeak") // The context is process-scoped. The Activity and service detach on destruction.
    private static RingSession instance;

    static RingSession get(Context context) {
        if (instance == null) instance = new RingSession(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final SharedPreferences devices;
    private final SharedPreferences gestures;
    private final SyncRuntime runtime;
    private final PcRelay pcRelay;
    private final Handler main = new Handler(Looper.getMainLooper());
    final RingClient client;
    private final SyncEngine syncEngine;
    private final DeviceInfoStore deviceInfo;
    private final GlassesMode glassesMode;
    private final MediaState mediaState;
    private MainActivity ui;
    private RingControlService control;
    private RingClient.State state = RingClient.State.IDLE;
    private String detail = "尚未连接戒指";
    private String address, connectingAddress, connectingName;
    private int battery = -1;
    private boolean changingMode;
    private int manualMeasureDepth;
    private boolean forwardToPc;
    private String relayStatus = "局域网转发已关闭";
    private RingClient.Listener backgroundReader;
    private static final long[] RECONNECT_DELAYS_MS = { 1500, 3000, 6000, 10000, 30000, 60000 };
    private int reconnectAttempt;
    private final Runnable reconnectTask = this::reconnectFromBackground;

    private RingSession(Context context) {
        this.context = context;
        runtime = SyncRuntime.get(context);
        client = new RingClient(context, this);
        syncEngine = new SyncEngine(context, runtime, client);
        deviceInfo = new DeviceInfoStore(this.context);
        glassesMode = GlassesMode.get(context);
        mediaState = MediaState.get(context);
        devices = context.getSharedPreferences("device", Context.MODE_PRIVATE);
        gestures = GestureActions.preferences(context);
        pcRelay = new PcRelay(main::post, status -> {
            relayStatus = status;
            if (ui != null) ui.updateRelayStatus();
        });
        address = devices.getString("address", "");
    }

    void attach(MainActivity activity) {
        ui = activity;
        activity.onBattery(battery);
        activity.onState(state, detail);
    }

    SyncEngine syncEngine() { return syncEngine; }
    DeviceInfoStore deviceInfo() { return deviceInfo; }
    String address() { return address; }
    String deviceName() { return devices.getString("name", ""); }
    String detail() { return detail; }
    int battery() { return battery; }

    /**
     * 常驻通知用的电量：本次连接已读到的值优先；内存值因断开（IDLE 置 -1）或进程重建丢失时，
     * 回退到该戒指最近一次成功读到并保存在 device 偏好里的电量。从未读到则仍为 -1（显示 --）。
     */
    int batteryForNotification() {
        if (battery >= 0 && battery <= 100) return battery;
        if (address == null || address.isEmpty() || !devices.contains("battery." + address)) return -1;
        int stored = devices.getInt("battery." + address, -1);
        return stored >= 0 && stored <= 100 ? stored : -1;
    }

    /** 后台采集使用独立连接时，把戒指回报的电量记到同一会话，供常驻通知显示。 */
    void noteBattery(int percent) {
        rememberBattery(percent);
    }

    /** 后台独立连接读到 opcode 3 时，把充电态写入按 MAC 的设备信息缓存。 */
    void noteCharging(String mac, boolean charging) {
        String target = mac != null && !mac.isEmpty() ? mac : address;
        if (target == null || target.isEmpty()) target = connectingAddress;
        if (target != null && !target.isEmpty()) deviceInfo.putCharging(target, charging);
    }

    /** Background client reports percent and charging together. */
    void noteBatteryCharging(String mac, int percent, boolean charging) {
        noteCharging(mac, charging);
        ChargeFullNotifier.onBattery(context, mac != null && !mac.isEmpty() ? mac : address, percent, charging);
        noteBattery(percent);
    }

    private void rememberBattery(int percent) {
        if (percent < 0 || percent > 100) return;
        battery = percent;
        String ring = address != null && !address.isEmpty() ? address : connectingAddress;
        if (ring != null && !ring.isEmpty()) devices.edit().putInt("battery." + ring, percent).apply();
        GestureKeepAliveService.refreshStatus(context);        if (ui != null) ui.onBattery(percent);
    }
    /** T21：最近一次成功同步并保存数据的时间戳（设备偏好 sync.<mac>，无记录为 0）。 */
    long lastSyncAt() { return runtime.settings.lastSync(address); }
    RingClient.State state() { return state; }
    boolean paused() { return state == RingClient.State.IDLE && RingHandoff.isPaused(context, address); }

    /** Foreground app package known to the accessibility service, or null when unavailable. */
    String foregroundPackage() { return control != null ? control.currentPackage() : null; }

    /** Abort an in-flight automatic sync so a ring operation (gesture/alarm/monitoring) can run. */
    void prepareForUserAction() { syncEngine.abortForUserAction(); }

    /** T17：手动测量抢占自动同步，结束前禁止 onState 提前恢复同步。 */
    void beginManualMeasureAction() {
        if (manualMeasureDepth == 0) {
            manualMeasureDepth = 1;
            try {
                prepareForUserAction();
            } catch (RuntimeException ex) {
                manualMeasureDepth = 0;
                throw ex;
            }
        } else {
            manualMeasureDepth++;
        }
    }

    /** T17：手动测量结束（含结果/失败/取消）后统一恢复此前被打断的同步。 */
    void endManualMeasureAction() {
        if (manualMeasureDepth == 0) return;
        manualMeasureDepth--;
        if (manualMeasureDepth == 0) syncEngine.onUserActionFinished();
    }

    void detach(MainActivity activity) {
        if (ui != activity) return;
        ui = null;
        closeIfUnused();
    }

    void attach(RingControlService service) {
        control = service;
        client.clearPendingGestures();
        PowerManager power = context.getSystemService(PowerManager.class);
        client.setTouchPriority(power == null || power.isInteractive());
        if (ui != null) ui.updateGesturePermission();
        GestureKeepAliveService.sync(context);
        if (state == RingClient.State.IDLE) scheduleGestureReconnect(0);
    }

    /** 屏幕亮起时用短连接间隔保证触控灵敏；息屏切回均衡间隔降低后台耗电。 */
    void setScreenInteractive(boolean interactive) {
        client.setTouchPriority(interactive);
    }

    void detach(RingControlService service) {
        if (control != service) return;
        control = null;
        client.clearPendingGestures();
        cancelGestureReconnect();
        if (ui != null) ui.updateGesturePermission();
        closeIfUnused();
        releaseIdleConnection();
        GestureKeepAliveService.sync(context);
    }

    boolean shouldKeepGestureAlive() {
        // 夜间省电窗口内不维持手势长连，也不排队重连。
        if (NightPowerSaving.active(context)) return false;
        return control != null && keepsGestureConnection() && !address.isEmpty()
                && !RingHandoff.isPaused(context, address);
    }

    /**
     * 进入夜间省电窗口：取消重连并断开当前 BLE（不调用 disconnectByUser，避免写入 handoff 暂停）。
     * 若正在同步，等本次结束后由 {@link #onState} 再断。
     */
    void suspendForNightPowerSaving() {
        cancelGestureReconnect();
        if (syncEngine.syncing()) return;
        if (state == RingClient.State.IDLE || state == RingClient.State.SCANNING) return;
        client.disconnect();
    }

    /** 离开夜间省电窗口：若用户侧仍应保活，立即重连。 */
    void resumeAfterNightPowerSaving() {
        if (!shouldKeepGestureAlive()) return;
        if (state == RingClient.State.IDLE) kickReconnect("night power saving ended");
    }

    private void cancelGestureReconnect() {
        main.removeCallbacks(reconnectTask);
    }

    private void scheduleGestureReconnect(long delayMs) {
        if (!shouldKeepGestureAlive() || state != RingClient.State.IDLE || changingMode) return;
        main.removeCallbacks(reconnectTask);
        long delay = delayMs >= 0 ? delayMs
                : RECONNECT_DELAYS_MS[Math.min(reconnectAttempt, RECONNECT_DELAYS_MS.length - 1)];
        reconnectAttempt++;
        Log.i("Xleaptic", "schedule ring reconnect in " + delay + " ms");
        main.postDelayed(reconnectTask, delay);
    }

    private void reconnectFromBackground() {
        if (!shouldKeepGestureAlive() || state != RingClient.State.IDLE || changingMode) return;
        connectingAddress = address;
        connectingName = devices.getString("name", address);
        Log.i("Xleaptic", "background ring reconnect");
        client.connect(address);
    }

    /** 亮屏/解锁/蓝牙恢复或任务被划掉时，立即结束当前重连等待。 */
    void kickReconnect(String reason) {
        if (!shouldKeepGestureAlive() || changingMode || state != RingClient.State.IDLE) return;
        cancelGestureReconnect();
        reconnectAttempt = 0;
        Log.i("Xleaptic", "kick ring reconnect: " + reason);
        scheduleGestureReconnect(0);
    }

    boolean canControlOtherApps() { return control != null; }

    boolean forwardsToPc() { return forwardToPc; }
    String relayStatus() { return relayStatus; }

    void startPcRelay(String host, String code) {
        client.clearPendingGestures();
        forwardToPc = true;
        devices.edit().putString("pc_relay_host", host).apply();
        pcRelay.connect(host, code);
    }

    void stopPcRelay() {
        client.clearPendingGestures();
        forwardToPc = false;
        pcRelay.disconnect();
    }

    void setChangingMode(boolean changing) {
        changingMode = changing;
        client.clearPendingGestures();
        if (changing) {
            syncEngine.abortForUserAction();
        } else {
            closeIfUnused();
            GestureKeepAliveService.sync(context);
            if (state == RingClient.State.IDLE) scheduleGestureReconnect(0);
            syncEngine.onUserActionFinished();
        }
    }

    private boolean keepsGestureConnection() {
        String current = state == RingClient.State.CONNECTING ? connectingAddress : address;
        return control != null && state != RingClient.State.SCANNING
                && (changingMode || GestureActions.enabled(gestures, current));
    }

    private void closeIfUnused() {
        if (ui != null) return;
        if (control == null && forwardToPc) stopPcRelay();
        if (state == RingClient.State.IDLE) return;
        if (!keepsGestureConnection()) {
            cancelGestureReconnect();
            client.close();
            GestureKeepAliveService.sync(context);
        }
    }

    private boolean isOffscreen() { return ui == null || !ui.isVisible(); }

    private boolean idleOffscreen() {
        return isOffscreen() && !keepsGestureConnection()
                && (state == RingClient.State.READY || state == RingClient.State.SCANNING);
    }

    void releaseIdleConnection() {
        if (runtime.settings.collects(address) && idleOffscreen()) client.disconnect();
    }

    boolean canReuseForBackground(String ring) {
        return state == RingClient.State.READY && backgroundReader == null && !changingMode
                && ring.equals(address) && isOffscreen() && keepsGestureConnection();
    }

    /**
     * M1: background capture via SyncEngine (same planner / single-flight as foreground).
     * Returns false when the gesture connection cannot be reused — caller may connect itself
     * and use {@link #planForBackgroundCapture} with its own client.
     */
    boolean captureViaEngine(String ring, Runnable onComplete) {
        if (!canReuseForBackground(ring)) return false;
        syncEngine.backgroundCapture(ring, onComplete);
        return true;
    }

    /** Same SyncPlanner window SyncJob previously invented via daysToRead(). */
    boolean[] planForBackgroundCapture(String ring) {
        return syncEngine.planForCapture(ring);
    }

    /** @deprecated M1 kept for safety; SyncJob prefers {@link #captureViaEngine}. */
    void syncForBackground(int days, BooleanSupplier keepSyncing, RingClient.Listener reader) {
        backgroundReader = reader;
        client.sync(days, keepSyncing);
    }

    void scan(boolean nearby) {
        BleSession.claimForeground(this, client::disconnect, this::idleOffscreen);
        client.scan(address, nearby);
    }

    void connect(String mac, String name) {
        BleSession.claimForeground(this, client::disconnect, this::idleOffscreen);
        cancelGestureReconnect();
        reconnectAttempt = 0;
        connectingAddress = mac;
        connectingName = name;
        client.connect(mac);
    }

    void disconnectByUser() {
        String ring = state == RingClient.State.CONNECTING ? connectingAddress : address;
        RingHandoff.pause(context, ring);
        cancelGestureReconnect();
        if (forwardToPc) stopPcRelay();
        client.disconnect();
        GestureKeepAliveService.sync(context);
    }

    @Override public void onState(RingClient.State next, String message) {
        RingClient.State previous = state;
        boolean becameReady = next == RingClient.State.READY && previous == RingClient.State.CONNECTING;
        boolean batchFinished = next == RingClient.State.READY && previous == RingClient.State.SYNCING;
        if (becameReady) {
            address = connectingAddress;
            devices.edit().putString("address", address).putString("name", connectingName).apply();
            GestureKeepAliveService.refreshStatus(context);
            CallReminderCoordinator.get(context).onSessionReady();
            SyncJobs.reconcile(context, runtime.settings);
            SyncJobs.requestExports(context, runtime.settings, address);
        }
        state = next;
        detail = message;
        if (next == RingClient.State.IDLE) {
            battery = -1;
            CallReminderCoordinator.get(context).onSessionEnded();
            GestureKeepAliveService.refreshStatus(context);
            BleSession.releaseForeground(this);
            scheduleGestureReconnect(-1);
            GestureKeepAliveService.sync(context);
            if (previous == RingClient.State.SYNCING || syncEngine.syncing()) syncEngine.onDisconnected(address);
        } else if (next == RingClient.State.READY) {
            reconnectAttempt = 0;
            cancelGestureReconnect();
            GestureKeepAliveService.sync(context);
            if (becameReady) {
                syncEngine.onReady(address);
                // If auto sync did not start, still refresh DeviceSupport(60) while idle.
                main.post(() -> {
                    if (state != RingClient.State.READY || syncEngine.syncing()) return;
                    if (NightPowerSaving.active(context)) {
                        client.disconnect();
                        return;
                    }
                    client.probeDeviceSupport();
                });
            } else if (batchFinished && !changingMode && manualMeasureDepth == 0 && !syncEngine.inAbort()
                    && !syncEngine.syncing() && syncEngine.resumeAfterUserAction()) syncEngine.onUserActionFinished();
            // 夜间省电：同步结束后（或非同步的 READY）断开长连，避免窗口内继续维持 GATT。
            if (NightPowerSaving.active(context) && !syncEngine.syncing()) {
                main.post(() -> {
                    if (NightPowerSaving.active(context)
                            && state == RingClient.State.READY
                            && !syncEngine.syncing()) {
                        client.disconnect();
                    }
                });
            }
        } else if (next == RingClient.State.SYNCING && syncEngine.syncing()) {
            syncEngine.onProgress(message, client.syncDone(), client.syncTotal());
        }
        if (ui != null) ui.onState(next, message);
        if (next == RingClient.State.READY && isOffscreen()) main.post(this::releaseIdleConnection);
    }

    @Override public void onDevice(RingClient.Discovery device) {
        if (ui != null) ui.onDevice(device);
    }

    @Override public void onBattery(int percent) {
        rememberBattery(percent);
    }

    @Override public void onBattery(int percent, boolean charging) {
        String mac = address != null && !address.isEmpty() ? address : connectingAddress;
        if (mac != null && !mac.isEmpty()) deviceInfo.putCharging(mac, charging);
        ChargeFullNotifier.onBattery(context, mac, percent, charging);
        if (new SyncScheduleSettings(context).pauseWhenCharging()) {
            SyncJobs.reconcile(context, runtime.settings);
        }
        rememberBattery(percent);
    }

    @Override public void onDisInfo(String firmware, String hardware, String software) {
        String mac = connectingAddress != null && !connectingAddress.isEmpty() ? connectingAddress : address;
        if (mac == null || mac.isEmpty()) mac = devices.getString("address", "");
        deviceInfo.putDis(mac, firmware, hardware, software);
        Log.i("Xleaptic", "DIS fw=" + firmware + " hw=" + hardware + " sw=" + software);
    }

    @Override public void onDeviceSupport(byte[] bitmap) {
        String mac = address != null && !address.isEmpty() ? address : connectingAddress;
        if (mac == null || mac.isEmpty()) mac = devices.getString("address", "");
        deviceInfo.putSupport(mac, bitmap);
        Log.i("Xleaptic", "DeviceSupport " + io.github.xleaptic.protocol.DeviceSupport.toHex(bitmap));
    }

    @Override public void onGesture(Gesture gesture) {
        android.util.Log.i("Xleaptic", "ring gesture " + gesture);
        if (state != RingClient.State.READY && state != RingClient.State.SYNCING) return;
        MainActivity foreground = ui != null && ui.handlesForegroundGestures() ? ui : null;
        if (foreground != null && foreground.previewGesture(address, gesture)) return;
        if (changingMode || !GestureActions.enabled(gestures, address)) return;
        if (forwardToPc) {
            // Keep the selected destination even when the PC is unavailable.
            if (foreground != null || control != null) pcRelay.send(gesture);
            return;
        }
        boolean canQueryForeground = control != null;
        String foregroundPackage = canQueryForeground ? control.currentPackage() : null;
        GestureActions.noteForegroundPackage(foregroundPackage);
        SchemeScope.Match scope = SchemeScope.match(context, foregroundPackage);
        boolean needMusicState = ContextRouter.requiresMusicState(glassesMode, scope, context);
        boolean notificationAccess = false;
        MediaState.Kind musicKind = MediaState.Kind.NONE;
        if (needMusicState) {
            notificationAccess = mediaState.hasNotificationAccess();
            musicKind = mediaState.musicKind(foregroundPackage);
            if (musicKind == MediaState.Kind.NONE && notificationAccess && canQueryForeground
                    && mediaState.audioActive() && foregroundPackage == null) {
                // 通知使用权已授权但 MediaSession 列表为空/过期，且系统音频仍在播放时，
                // 懒查询一次前台包名，避免把短视频声音误判为音乐，同时修复长时间休眠后切歌失效。
                String current = control.currentPackage();
                if (current != null) {
                    foregroundPackage = current;
                    musicKind = mediaState.musicKind(current);
                }
            }
        }
        boolean musicPlaying = musicKind == MediaState.Kind.PLAYING;
        boolean musicSessionActive = musicKind != MediaState.Kind.NONE;
        GestureSchemes.Scene scene = ContextRouter.scene(glassesMode, musicPlaying, musicSessionActive,
                foregroundPackage, context, scope);
        GestureActions.Action action = GestureSchemes.action(context, scene, gesture);
        Boolean recording = glassesMode.recordingState();
        android.util.Log.i("Xleaptic", "route scene=" + scene + " action=" + action + " music=" + musicKind
                + " fg=" + foregroundPackage + " notify=" + notificationAccess
                + (recording == null ? "" : " rec=" + recording));
        if (ContextRouter.suppressGlassesAction(action, recording)) {
            android.util.Log.i("Xleaptic", "route suppressed (recording=" + recording + ") action=" + action);
            return;
        }
        GestureActions.runSelected(context, client, state == RingClient.State.READY, control, foreground,
                address, gesture, scene, action, musicPlaying, foregroundPackage);
    }

    /**
     * 前台自动同步与手动同步结束后都刷新常驻通知电量。
     * 同步队列里的电量应答若没有落到会话，且当前仍未知，则在 READY 时补读一次 0x03。
     */
    /** 后台采集保存完成：存储线程回调，切回主线程再刷新通知，必要时补读电量。 */
    void refreshBatteryAfterBackgroundSync() {
        main.post(this::refreshBatteryAfterSync);
    }
    private void refreshBatteryAfterSync() {
        GestureKeepAliveService.refreshStatus(context);
        if (batteryForNotification() < 0 && client.isReady()) client.readBattery();
    }
    @Override public void onSyncResult(List<Sample> samples, boolean complete, String message) {
        refreshBatteryAfterSync();
        if (backgroundReader != null) {
            RingClient.Listener reader = backgroundReader;
            backgroundReader = null;
            reader.onSyncResult(samples, complete, message);
            return;
        }
        String ring = address;
        long batch = client.lastBatchId();
        io.github.xleaptic.protocol.SyncReport report = client.lastReport();
        ZoneId zone = ZoneId.systemDefault();
        runtime.storage.execute(() -> {
            try {
                runtime.save(context, ring, samples, zone, complete);
                if (report != null) {
                    // 同步诊断（v0.6.1）：每个请求的 收帧/解码/入库/状态，供「我的 · 同步诊断」查看。
                    context.getSharedPreferences("sync_state", Context.MODE_PRIVATE).edit()
                            .putString("report." + ring, report.format()).apply();
                }
                main.post(() -> {
                    syncEngine.onSyncResult(ring, batch, complete, message);
                    if (!ring.equals(address)) return;
                    if (state == RingClient.State.READY) detail = message;
                    if (ui != null) ui.onSyncSaved(detail);
                });
            } catch (RuntimeException e) {
                Log.e("Xleaptic", "保存戒指数据失败", e);
                main.post(() -> { if (ui != null) ui.onSyncSaveError(e); });
            }
        });
    }
}
