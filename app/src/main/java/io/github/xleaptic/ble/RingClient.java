package io.github.xleaptic.ble;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import io.github.xleaptic.RingHandoff;
import io.github.xleaptic.protocol.DeviceCommands;
import io.github.xleaptic.protocol.DeviceCommands.Alarm;
import io.github.xleaptic.protocol.AlarmTable;
import io.github.xleaptic.protocol.HistoryReply;
import io.github.xleaptic.protocol.PressureBigDataReply;
import io.github.xleaptic.protocol.Monitoring;
import io.github.xleaptic.protocol.Monitoring.Metric;
import io.github.xleaptic.protocol.Gesture;
import io.github.xleaptic.protocol.ManualMeasureProtocol;
import io.github.xleaptic.protocol.RingTouch;
import io.github.xleaptic.protocol.RingProtocol;
import io.github.xleaptic.protocol.Sample;
import io.github.xleaptic.protocol.SerialHistory;
import io.github.xleaptic.protocol.SerialReply;
import io.github.xleaptic.protocol.SyncReport;

/** BLE session. Public calls and listener callbacks run on the main thread. */
public final class RingClient {
    public enum State { IDLE, SCANNING, CONNECTING, READY, SYNCING }
    public enum Source { CONNECTED, BONDED, ADVERTISEMENT }
    public enum Match { LAST_USED, COMMAND_SERVICE, NAME, UNKNOWN }

    public static final class Discovery {
        private static final Pattern RING_NAME = Pattern.compile("(?:^|[^a-z])(?:smart)?ring(?:$|[^a-z])");
        public final String address, name;
        public final Source source;
        public final Match match;
        public final boolean connectable;
        public final Integer rssi;

        Discovery(String address, String name, Source source, Match match, boolean connectable, Integer rssi) {
            this.address = address;
            this.name = name == null ? "" : name;
            this.source = source;
            this.match = match;
            this.connectable = connectable;
            this.rssi = rssi;
        }

        static Match identify(String address, String savedAddress, String name, boolean hasCommandService) {
            if (address.equalsIgnoreCase(savedAddress)) return Match.LAST_USED;
            if (hasCommandService) return Match.COMMAND_SERVICE;
            if (name != null) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.contains("leaptic") || lower.contains("oudmon") || lower.contains("戒指")
                        || RING_NAME.matcher(lower).find()) return Match.NAME;
            }
            return Match.UNKNOWN;
        }

        /** Combine system and advertising evidence for the same address during one scan. */
        public Discovery merge(Discovery newer) {
            Source bestSource = source.compareTo(newer.source) <= 0 ? source : newer.source;
            Match bestMatch = match.compareTo(newer.match) <= 0 ? match : newer.match;
            Integer latestRssi = newer.rssi == null ? rssi : newer.rssi;
            // Only adverts carry RSSI. A bonded device can be tried until an advert gives us evidence.
            boolean canConnect = bestSource == Source.CONNECTED || latestRssi == null
                    || (rssi != null && connectable) || (newer.rssi != null && newer.connectable);
            String bestName = newer.name.isEmpty() ? name : newer.name;
            return new Discovery(address, bestName, bestSource, bestMatch, canConnect, latestRssi);
        }
    }

    public interface Listener {
        void onState(State state, String detail);
        void onDevice(Discovery device);
        void onBattery(int percent);
        /** Charging from opcode-3 BatteryRsp frame[2]==1; default keeps percent-only callers working. */
        default void onBattery(int percent, boolean charging) { onBattery(percent); }
        /** DIS 0x180A strings (2A26/2A27/2A28). Null entries mean that characteristic was absent. */
        default void onDisInfo(String firmware, String hardware, String software) {}
        /** DeviceSupport(60) capability bitmap (10 bytes). */
        default void onDeviceSupport(byte[] bitmap) {}
        default void onGesture(Gesture gesture) {}
        void onSyncResult(List<Sample> samples, boolean complete, String detail);
    }

    /** T17：手动测量（0x69/0x6A）回调；回调在主线程 batch 收尾后触发。 */
    public interface ManualMeasureCallback {
        /** 每次收到校验通过的 0x69 帧都会回调（含被忽略的 0 值进度帧），用于原始帧日志。 */
        default void onFrame(byte[] frame) {}
        void onResult(byte[] frame);
        void onFailure(byte[] frame, String error);
    }

    private static final class ManualHolder {
        final int type;
        final ManualMeasureCallback callback;
        byte[] resultFrame;
        byte[] candidate;
        byte[] failureFrame;
        String failure;
        boolean cancelled;

        ManualHolder(int type, ManualMeasureCallback callback) {
            this.type = type;
            this.callback = callback;
        }
    }

    private interface Response {
        boolean accept(byte[] data);

        /**
         * When > 0, the request finishes successfully once no new frame arrived for this many ms
         * after {@link #settleReady()} became true (used for multi-frame serial replies whose frame
         * count the firmware does not announce).
         */
        default long settleMs() { return 0; }

        default boolean settleReady() { return false; }

        /** Failure does not fail the batch (e.g. pressure setting pre-read falls back to 0x37). */
        default boolean tolerateFailure() { return false; }

        /** Called once when the request terminates with an error (timeout, ring error, bad data). */
        default void onFailure(String error) {}

        /** Called when a quiet window closes the request successfully before accept() returned true. */
        default void onSettled() {}
    }

    private static final class Request {
        /** T48 队列优先级：普通同步/命令=0，消息/来电提醒=1，停震=2，手动测量停止包=3。 */
        static final int PRIORITY_NORMAL = 0;
        static final int PRIORITY_ALERT = 1;
        static final int PRIORITY_STOP = 2;
        static final int PRIORITY_MANUAL_STOP = 3;

        final String label;
        final boolean serial;
        final byte[] packet;
        final int timeoutMs;
        final Response response;
        final SyncReport.Row row;
        final int manualType;
        final boolean manualStop;
        final int priority;
        final long enqueuedAt;

        Request(String label, boolean serial, byte[] packet, int timeoutMs, Response response) {
            this(label, serial, packet, timeoutMs, response, null, 0, false);
        }

        Request(String label, boolean serial, byte[] packet, int timeoutMs, Response response, SyncReport.Row row) {
            this(label, serial, packet, timeoutMs, response, row, 0, false);
        }

        Request(String label, boolean serial, byte[] packet, int timeoutMs, Response response, SyncReport.Row row,
                int manualType, boolean manualStop) {
            this(label, serial, packet, timeoutMs, response, row, manualType, manualStop, PRIORITY_NORMAL);
        }

        Request(String label, boolean serial, byte[] packet, int timeoutMs, Response response, SyncReport.Row row,
                int manualType, boolean manualStop, int priority) {
            this.label = label;
            this.serial = serial;
            this.packet = packet;
            this.timeoutMs = timeoutMs;
            this.response = response;
            this.row = row;
            this.manualType = manualType;
            this.manualStop = manualStop;
            this.priority = priority;
            this.enqueuedAt = SystemClock.elapsedRealtime();
        }
    }

    private final Listener listener;
    private final Context app;
    private final PowerManager.WakeLock tapWakeLock;
    private Runnable stopWatchingHandoff;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GattLink link;
    private final List<Request> queue = new ArrayList<>();
    private final ArrayList<String> failures = new ArrayList<>();
    private final Runnable timeout = this::onTimeout;
    private State state = State.IDLE;
    private Request active;
    private boolean writeDone, responseDone, todayHasSteps;
    private boolean settling;
    private SyncReport report, lastReport;
    private boolean syncing;
    private int syncDone, syncTotal;
    private long batchSeq, lastBatchId;
    private ArrayList<Sample> collected;
    private String success;
    private Runnable afterBatch;
    private BooleanSupplier keepSyncing;
    private Runnable onBatchAborted;
    private long connectionId;
    private boolean alarmSlotsRejected;
    private ManualHolder manual;
    private long lastManualStopAt = -1;
    private int lastManualStopType = -1;
    private final RingTouch touch = new RingTouch();
    /** TYPE_BATTERY=12 notify arrived while busy — refresh opcode 3 when idle. */
    private boolean pendingBatteryRefresh;
    private long lastButtonAt = -1;
    private final Runnable finishTaps = this::flushTaps;

    private void flushTaps() {
        releaseTapWakeLock();
        touch.flush(listener::onGesture);
    }

    /** 连击窗的截止时刻 = 最后一击的到帧时刻 + TAP_WINDOW_MS；按到帧时间算剩余，避免处理延迟吃掉窗口。 */
    private void scheduleFinishTaps(long lastTapArrival) {
        long remaining = RingTouch.remainingWindow(lastTapArrival, SystemClock.elapsedRealtime());
        if (remaining <= 0L) {
            flushTaps();
            return;
        }
        main.postDelayed(finishTaps, remaining);
    }

    private void holdTapWakeLock() {
        try {
            tapWakeLock.acquire(RingTouch.TAP_WINDOW_MS + 1500);
        } catch (RuntimeException ignored) {}
    }

    private void releaseTapWakeLock() {
        try {
            if (tapWakeLock.isHeld()) tapWakeLock.release();
        } catch (RuntimeException ignored) {}
    }

    public RingClient(Context context, Listener listener) {
        this.listener = listener;
        app = context.getApplicationContext();
        PowerManager power = app.getSystemService(PowerManager.class);
        tapWakeLock = power == null ? null
                : power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xleaptic:tap-window");
        if (tapWakeLock != null) tapWakeLock.setReferenceCounted(false);
        link = new GattLink(context, main, this);
    }

    private void status(State next, String detail) {
        state = next;
        listener.onState(next, detail);
    }

    public void scan(String savedAddress, boolean scanNearby) {
        if (state == State.SYNCING) return;
        try {
            link.scan(savedAddress, scanNearby);
            if (scanNearby) status(State.SCANNING, "正在扫描附近设备");
            else status(State.IDLE, "已检查系统已连接和已配对的戒指");
        } catch (SecurityException ex) {
            abort("请允许蓝牙扫描和连接权限");
        } catch (IllegalStateException ex) {
            abort(ex.getMessage());
        }
    }

    /** Called once for a short-lived background sync or alarm client, on the main thread. */
    public void connectInBackground(Context context, String address) {
        if (RingHandoff.isPaused(context, address)) {
            idle(RingHandoff.PAUSED_MESSAGE);
            return;
        }
        stopWatchingHandoff = RingHandoff.onPause(context, address, () -> abort(RingHandoff.PAUSED_MESSAGE));
        connect(address);
    }

    public void setTouchPriority(boolean high) {
        link.setTouchPriority(high);
    }

    public void connect(String address) {
        if (state == State.SYNCING) return;
        clearPendingGestures();
        try {
            link.connect(address);
            status(State.CONNECTING, "正在连接并订阅戒指通知");
        } catch (SecurityException ex) {
            abort("请允许蓝牙连接权限");
        } catch (IllegalArgumentException ex) {
            abort("蓝牙设备地址无效，请重新扫描");
        } catch (IllegalStateException ex) {
            abort(ex.getMessage());
        }
    }

    public void disconnect() {
        abort("已断开连接");
    }

    public void close() {
        disconnect();
    }

    void found(Discovery device) {
        listener.onDevice(device);
    }

    void ready() {
        alarmSlotsRejected = false;
        connectionId++;
        pendingBatteryRefresh = false;
        status(State.READY, link.hasSerial() ? "戒指已连接" : "戒指已连接，睡眠、血氧和体温通道不可用");
    }

    /** Called from GattLink after DIS characteristic reads (or timeout/skip). */
    void onDisInfo(String firmware, String hardware, String software) {
        listener.onDisInfo(firmware, hardware, software);
    }

    /**
     * DeviceSupport(60) when idle READY. Timeout tolerated; must not run inside {@link #ready()}
     * or it would flip SYNCING before SyncEngine.onReady can start a batch.
     */
    public boolean probeDeviceSupport() {
        if (state != State.READY || active != null || !queue.isEmpty() || manual != null || syncing) {
            return false;
        }
        enqueueDeviceSupportProbe();
        next();
        return true;
    }

    private void enqueueDeviceSupportProbe() {
        Response response = new Response() {
            @Override public boolean accept(byte[] frame) {
                try {
                    byte[] bitmap = io.github.xleaptic.protocol.DeviceSupport.parseBitmap(frame);
                    listener.onDeviceSupport(bitmap);
                } catch (IllegalArgumentException ignored) {}
                return true;
            }
            @Override public boolean tolerateFailure() { return true; }
        };
        queue.add(new Request("读取设备能力", false,
                io.github.xleaptic.protocol.DeviceSupport.request(), 4000, response, null));
    }

    private void abort(String detail) {
        link.close();
        idle(detail);
    }

    void idle(String detail) {
        if (stopWatchingHandoff != null) {
            stopWatchingHandoff.run();
            stopWatchingHandoff = null;
        }
        ArrayList<Sample> partial = collected;
        Runnable aborted = onBatchAborted;
        ManualHolder abortedManual = manual;
        if (abortedManual != null && !abortedManual.cancelled) {
            abortedManual.failure = abortedManual.failure == null ? detail : abortedManual.failure;
        }
        clearPendingGestures();
        reset();
        status(State.IDLE, detail);
        if (aborted != null) aborted.run();
        if (partial != null) listener.onSyncResult(partial, false, "同步中断：" + detail);
    }

    public void clearPendingGestures() {
        main.removeCallbacks(finishTaps);
        releaseTapWakeLock();
        touch.reset();
    }

    private void reset() {
        main.removeCallbacks(timeout);
        active = null;
        settling = false;
        queue.clear();
        collected = null;
        failures.clear();
        todayHasSteps = false;
        syncing = false;
        report = null;
        afterBatch = null;
        keepSyncing = null;
        onBatchAborted = null;
        manual = null;
    }

    public void sync(int days) {
        sync(days, () -> true);
    }

    public void sync(int days, BooleanSupplier keepSyncing) {
        if (days < 1 || days > 7) throw new IllegalArgumentException("days must be 1..7");
        boolean[] plan = new boolean[days];
        Arrays.fill(plan, true);
        sync(plan, days, keepSyncing);
    }

    /**
     * Syncs the planned day offsets (index 0 = today, must be true) and reads the last serialDays
     * days from the serial history channel. Queue order and decoding match the original sync.
     */
    public void sync(boolean[] plan, int serialDays, BooleanSupplier keepSyncing) {
        if (state != State.READY) return;
        if (plan == null || plan.length == 0 || plan.length > 7 || !plan[0])
            throw new IllegalArgumentException("plan must include today");
        if (serialDays < 1 || serialDays > 7) throw new IllegalArgumentException("serialDays must be 1..7");
        this.keepSyncing = keepSyncing;
        ZonedDateTime now = ZonedDateTime.now();
        LocalDate today = now.toLocalDate();
        collected = new ArrayList<>();
        success = "同步完成";
        report = new SyncReport(System.currentTimeMillis());
        lastReport = null;
        syncing = true;
        batchSeq++;
        lastBatchId = batchSeq;
        syncDone = 0;
        syncTotal = 0;
        enqueueDeviceSupportProbe();
        enqueue("校准时间", RingProtocol.clock(now), 3000, frame -> true, true);
        if (link.hasSerial()) {
            for (int offset = 0; offset < serialDays && offset < plan.length; offset++) {
                if (!plan[offset]) continue;
                String suffix = offset == 0 ? "今天" : offset + " 天前";
                sleep("读取睡眠及小睡 · " + suffix, offset, now, plan);
                serial("读取血氧 · " + suffix, 42, offset, now, plan);
                serial("读取体温 · " + suffix, 37, offset, now, plan);
            }
        } else {
            failures.add("睡眠、血氧、体温（设备历史通道不可用）");
        }
        for (int offset = 0; offset < plan.length; offset++) {
            if (!plan[offset]) continue;
            history("心率", 21, offset, now);
            history("心率变异性", 57, offset, now);
            history("步数", 67, offset, now);
        }
        // Read pressure setting once before pressure sync: frame[3] > 0 selects BigData 123,
        // otherwise (or on read failure) fall back to the 0x37 command path. Never write 54 here.
        final boolean[] pressureDispatched = {false};
        SyncReport.Row pressureSettingRow = report == null ? null : report.add("读取压力设置", "command");
        Response pressureSetting = new Response() {
            @Override public boolean accept(byte[] frame) {
                int b3 = frame.length > 3 ? frame[3] & 255 : 0;
                if (pressureSettingRow != null) {
                    pressureSettingRow.frames++;
                    pressureSettingRow.note("frame[3]=" + b3 + " → "
                            + (b3 > 0 ? "BigData action 123" : "0x37 (55) 路径"));
                }
                dispatchPressure(b3, pressureDispatched, plan, now);
                return true;
            }

            @Override public boolean tolerateFailure() { return true; }

            @Override public void onFailure(String error) {
                if (pressureSettingRow != null) {
                    pressureSettingRow.note("读取失败（" + error + "）→ 回退 0x37 (55) 路径");
                }
                dispatchPressure(0, pressureDispatched, plan, now);
            }
        };
        queue.add(new Request("读取压力设置", false, RingProtocol.command(54, 1), 3000,
                pressureSetting, pressureSettingRow));
        enqueue("读取今日总步数", RingProtocol.command(72), 5000, frame -> {
            int count = RingProtocol.todaySteps(frame);
            collected.add(new Sample(Sample.STEPS_TOTAL,
                    today.atStartOfDay(now.getZone()).toInstant().toEpochMilli(),
                    now.toInstant().toEpochMilli(), count));
            return true;
        }, true);
        enqueue("读取电量", RingProtocol.command(3), 5000, frame -> {
            RingProtocol.Battery bat = RingProtocol.batteryInfo(frame);
            listener.onBattery(bat.percent, bat.charging);
            return true;
        }, true);
        int pressureDays = 0;
        for (boolean day : plan) if (day) pressureDays++;
        syncTotal = queue.size() + pressureDays;
        next();
    }

    private void dispatchPressure(int pressureB3, boolean[] dispatched, boolean[] plan, ZonedDateTime now) {
        if (dispatched[0]) return;
        dispatched[0] = true;
        for (int offset = 0; offset < plan.length; offset++) {
            if (!plan[offset]) continue;
            String suffix = offset == 0 ? "今天" : offset + " 天前";
            if (pressureB3 > 0) pressureBigData("读取压力(BigData 123) · " + suffix, offset, now);
            else history("压力", 55, offset, now);
        }
    }

    private void pressureBigData(String label, int offset, ZonedDateTime now) {
        SyncReport.Row row = report == null ? null : report.add(label, "serial");
        long daySeconds = now.toLocalDate().minusDays(offset).toEpochDay() * 86_400L;
        byte[] packet = RingProtocol.pressureBigDataRequest(daySeconds);
        SerialHistory stream = new SerialHistory();
        Response response = new Response() {
            @Override public boolean accept(byte[] chunk) {
                for (byte[] frame : stream.feed(chunk)) {
                    if ((frame[1] & 255) != 123) continue;
                    if (row != null) row.frames++;
                    try {
                        PressureBigDataReply.Data data = PressureBigDataReply.parse(frame);
                        List<Sample> decoded = PressureBigDataReply.decode(data, offset, now);
                        collected.addAll(decoded);
                        if (row != null) {
                            row.decoded = decoded.size();
                            row.kept = decoded.size();
                            row.note("ts=" + data.timestamp + " · 间隔 " + (data.interval <= 0 ? 30 : data.interval)
                                    + " 分 · 值字节 " + data.values.length);
                        }
                        return true;
                    } catch (IllegalArgumentException ex) {
                        if (row != null) row.note("解析失败：" + ex.getMessage());
                        return false;
                    }
                }
                return false;
            }
        };
        queue.add(new Request(label, true, packet, 12000, response, row));
    }

    /** Diagnostics of the most recently finished batch (null when the last run was aborted). */
    public SyncReport lastReport() { return lastReport; }

    /** Aborts the active sync batch, keeping already collected samples and leaving the link connected. */
    public void abortSync() {
        if (state != State.SYNCING || !syncing) return;
        ArrayList<Sample> partial = collected;
        reset();
        status(State.READY, "同步已中止");
        if (partial != null) listener.onSyncResult(partial, false, "同步已中止");
    }

    private static final long HISTORY_SETTLE_MS = 900L;
    private static final int HISTORY_TIMEOUT_MS = 12000;
    private static final long SERIAL_SETTLE_MS = 900L;
    private static final int SERIAL_TIMEOUT_MS = 10000;
    private static final int SLEEP_TIMEOUT_MS = 12000;

    private void history(String metric, int opcode, int offset, ZonedDateTime now) {
        HistoryReply decoder = new HistoryReply(opcode, offset, now);
        String label = (offset == 0 ? "今天" : offset + " 天前") + " · " + metric;
        SyncReport.Row row = report == null ? null : report.add(label, "history");
        // One request = one command write with the day offset payload; collect all pages the ring
        // streams for that day, then advance to the next queued request.
        byte[] packet = RingProtocol.historyRequest(opcode, now.toLocalDate(), offset);
        final boolean[] finalized = {false};
        Response response = new Response() {
            @Override public boolean accept(byte[] frame) {
                if (row != null) row.frames++;
                boolean done;
                try {
                    done = decoder.accept(frame);
                } catch (IllegalArgumentException ex) {
                    // One malformed/unexpected packet must not discard the packets we can still read.
                    if (row != null) row.note("跳过异常帧：" + ex.getMessage());
                    return false;
                }
                if (!done) return false;
                finalizeHistory(decoder, opcode, offset, row, finalized, false);
                return true;
            }

            @Override public long settleMs() { return HISTORY_SETTLE_MS; }

            @Override public boolean settleReady() { return decoder.packets() > 0; }

            @Override public void onSettled() {
                finalizeHistory(decoder, opcode, offset, row, finalized, true);
            }
        };
        enqueue(label, packet, HISTORY_TIMEOUT_MS, response, row);
    }

    private void finalizeHistory(HistoryReply decoder, int opcode, int offset, SyncReport.Row row,
                                 boolean[] finalized, boolean quiet) {
        if (finalized[0]) return;
        finalized[0] = true;
        if (quiet) decoder.finishQuietly();
        collected.addAll(decoder.samples);
        if (row != null) {
            row.decoded = decoder.samples.size();
            row.kept = decoder.samples.size();
            StringBuilder note = new StringBuilder();
            if (quiet) note.append("安静窗口收尾（未收满）· ");
            note.append("间隔 ").append(decoder.intervalMinutes()).append(" 分 · 已收 ")
                    .append(decoder.packets()).append(" 包");
            if (decoder.total() > 0) note.append("/ 报告 ").append(decoder.total()).append(" 包");
            if (decoder.gaps() > 0) note.append(" · 缺 ").append(decoder.gaps()).append(" 包已补零");
            if (decoder.skippedPackets() > 0) note.append(" · 忽略 ").append(decoder.skippedPackets()).append(" 包");
            row.note(note.toString());
        }
        if (opcode == 67 && offset == 0) {
            for (Sample sample : decoder.samples) {
                if (sample.value > 0) todayHasSteps = true;
            }
        }
    }

    private SerialReply serialReply(int action, ZonedDateTime now, boolean[] plan, SyncReport.Row row) {
        LocalDate today = now.toLocalDate();
        return new SerialReply(action, now, s -> {
            LocalDate day = s.wakeDate != null ? s.wakeDate
                    : Instant.ofEpochMilli(s.startMillis).atZone(now.getZone()).toLocalDate();
            return planned(plan, day, today);
        }, s -> collected.add(s), row);
    }

    /** Per-day serial request (temperature 37 / SpO2 42): 1-byte daysBack payload. */
    private void serial(String label, int action, int daysBack, ZonedDateTime now, boolean[] plan) {
        SyncReport.Row row = report == null ? null : report.add(label, "serial");
        SerialReply reply = serialReply(action, now, plan, row);
        Request request = new Request(label, true, RingProtocol.serialRequest(action, daysBack), SERIAL_TIMEOUT_MS,
                new Response() {
                    @Override public boolean accept(byte[] chunk) { return reply.feed(chunk); }

                    // 37/42 never complete on the first frame; the quiet window collects all day frames.
                    @Override public long settleMs() { return SERIAL_SETTLE_MS; }

                    @Override public boolean settleReady() { return reply.settleReady(); }
                }, row);
        queue.add(request);
    }

    /**
     * Per-day sleep request: main protocol {daysBack, 1}; if it times out with no frame, enqueue
     * one fallback request {daysBack} at the head of the queue before moving to later days.
     */
    private void sleep(String label, int daysBack, ZonedDateTime now, boolean[] plan) {
        SyncReport.Row row = report == null ? null : report.add(label, "serial");
        SerialReply reply = serialReply(39, now, plan, row);
        Response primary = new Response() {
            boolean fallbackQueued;
            @Override public boolean accept(byte[] chunk) { return reply.feed(chunk); }

            @Override public long settleMs() { return SERIAL_SETTLE_MS; }

            @Override public boolean settleReady() { return reply.settleReady(); }

            @Override public boolean tolerateFailure() { return true; }

            @Override public void onFailure(String error) {
                if (fallbackQueued) return;
                fallbackQueued = true;
                if (row != null) row.note("主协议无应答（" + error + "）→ 回退 1 字节协议");
                enqueueSleepFallback(label + " · 回退", daysBack, now, plan);
            }
        };
        queue.add(new Request(label, true, RingProtocol.sleepRequest(daysBack), SLEEP_TIMEOUT_MS, primary, row));
    }

    private void enqueueSleepFallback(String label, int daysBack, ZonedDateTime now, boolean[] plan) {
        SyncReport.Row row = report == null ? null : report.add(label, "serial");
        SerialReply reply = serialReply(39, now, plan, row);
        Response response = new Response() {
            @Override public boolean accept(byte[] chunk) { return reply.feed(chunk); }

            @Override public long settleMs() { return SERIAL_SETTLE_MS; }

            @Override public boolean settleReady() { return reply.settleReady(); }
        };
        queue.add(0, new Request(label, true, RingProtocol.sleepFallbackRequest(daysBack),
                SLEEP_TIMEOUT_MS, response, row, 0, false, Request.PRIORITY_ALERT));
    }

    private static boolean planned(boolean[] plan, LocalDate day, LocalDate today) {
        if (day == null) return false;
        long offset = ChronoUnit.DAYS.between(day, today);
        return offset >= 0 && offset < plan.length && plan[(int) offset];
    }

    public void findRing() {
        if (state != State.READY) return;
        success = "已发送戒指震动指令";
        enqueue("寻找戒指", RingProtocol.command(80, 0x55, 0xaa), 5000, null);
        next();
    }

    long readyConnection() {
        return state == State.READY ? connectionId : -1;
    }

    /**
     * 同步结束后若常驻通知仍没有电量，补读一次已有的电量命令 0x03。
     * 只在 READY 且当前没有进行中的请求时发送，避免打断同步或手势命令队列。
     */
    public boolean readBattery() {
        if (state != State.READY || active != null || !queue.isEmpty() || manual != null || syncing) return false;
        pendingBatteryRefresh = false;
        enqueue("读取电量", RingProtocol.command(3), 5000, frame -> {
            RingProtocol.Battery bat = RingProtocol.batteryInfo(frame);
            listener.onBattery(bat.percent, bat.charging);
            return true;
        });
        next();
        return true;
    }
    
        /**
     * T37: Incoming call — enqueue ANCS warmup (Call, zero-base) + all 114 frames, then kick
     * the queue once. Do not call warmAncs+pushReminder separately: warmAncs→next() sets
     * State.SYNCING and the old pushReminder(READY-only) dropped every call push.
     */
    public boolean pushIncomingCall(String displayText) {
        if (state != State.READY && state != State.SYNCING) return false;
        if (displayText == null || displayText.isEmpty()) return false;
        boolean idle = active == null;
        enqueueWithPriority("ANCS预热 call",
                io.github.xleaptic.protocol.ReminderProtocol.setAncs(
                        io.github.xleaptic.protocol.MessagingAppKind.CALL, true), 3000, Request.PRIORITY_ALERT);
        java.util.List<byte[]> frames = io.github.xleaptic.protocol.ReminderProtocol.pushMsgFrames(
                io.github.xleaptic.protocol.ReminderProtocol.TYPE_PHONE_RING, displayText);
        if (frames.isEmpty()) return false;
        for (byte[] packet : frames) enqueueWithPriority("来电推送", packet, 3000, Request.PRIORITY_ALERT);
        if (idle) next();
        return true;
    }

    /**
     * T37: Message push — ANCS for kind + 114 frames in one kick (same READY→SYNCING trap as call).
     */
    public boolean pushAppMessage(io.github.xleaptic.protocol.MessagingAppKind kind, String text) {
        if (state != State.READY && state != State.SYNCING) return false;
        if (kind == null || text == null || text.isEmpty()) return false;
        boolean idle = active == null;
        enqueueWithPriority("ANCS预热 " + kind.hostKey,
                io.github.xleaptic.protocol.ReminderProtocol.setAncs(kind, true), 3000, Request.PRIORITY_ALERT);
        java.util.List<byte[]> frames = io.github.xleaptic.protocol.ReminderProtocol.pushMsgFrames(
                kind.pushMsgType & 0xff, text);
        if (frames.isEmpty()) return false;
        for (byte[] packet : frames) enqueueWithPriority("消息推送", packet, 3000, Request.PRIORITY_ALERT);
        if (idle) next();
        return true;
    }

    /**
     * T36/T37: ANCS warmup alone. Prefer {@link #pushIncomingCall} / {@link #pushAppMessage}.
     * Only kicks the queue when idle so a follow-up enqueue can join the same batch.
     */
    public boolean warmAncs(io.github.xleaptic.protocol.MessagingAppKind kind) {
        if ((state != State.READY && state != State.SYNCING) || kind == null) return false;
        boolean idle = active == null;
        enqueue("ANCS预热 " + kind.hostKey,
                io.github.xleaptic.protocol.ReminderProtocol.setAncs(kind, true), 3000, null);
        if (idle) next();
        return true;
    }

    /**
     * T36/T37: PushMsg 114 chunks. Allows SYNCING so packets can follow an ANCS enqueue.
     * Prefer {@link #pushAppMessage} when ANCS is also needed.
     */
    public boolean pushReminder(int type, String text) {
        if (state != State.READY && state != State.SYNCING) return false;
        java.util.List<byte[]> frames = io.github.xleaptic.protocol.ReminderProtocol.pushMsgFrames(type, text);
        if (frames.isEmpty()) return false;
        boolean idle = active == null;
        for (byte[] packet : frames) enqueue("消息推送", packet, 3000, null);
        if (idle) next();
        return true;
    }

    /**
     * Hangup stop vibration — opcode 81 payload 09 00 01 01 01 00.
     */
    public boolean stopCallVibration() {
        if (state != State.READY && state != State.SYNCING) return false;
        boolean idle = active == null;
        // T48: 先清掉尚未发出的来电推送与旧停震帧，防止 stop 发完后残留的 114 分片又把戒指震动触发。
        queue.removeIf(r -> "来电推送".equals(r.label) || "ANCS预热 call".equals(r.label)
                || "停止来电振动".equals(r.label));
        enqueueWithPriority("停止来电振动",
                io.github.xleaptic.protocol.ReminderProtocol.stopCallVibration(), 3000, Request.PRIORITY_STOP);
        if (idle) next();
        return true;
    }

    public boolean isReady() { return state == State.READY; }

    /**
     * T17：开始一次手动测量（0x69 [type,0,0]），复用 RingClient 单队列与单连接。
     * 测量结果/失败/超时/取消后都会先发送 0x6A 停止包（同 type 防抖），再回调结果。
     */
    public boolean startManualMeasure(int type, long timeoutMs, ManualMeasureCallback callback) {
        if (state != State.READY || !ManualMeasureProtocol.validType(type) || callback == null) return false;
        if (active != null || !queue.isEmpty() || manual != null) return false;
        failures.clear();
        report = null;
        collected = null;
        afterBatch = null;
        onBatchAborted = null;
        keepSyncing = null;
        success = "测量完成";
        syncing = true;
        batchSeq++;
        lastBatchId = batchSeq;
        syncDone = 0;
        syncTotal = 1;
        lastManualStopAt = -1;
        lastManualStopType = -1;
        ManualHolder holder = new ManualHolder(type, callback);
        manual = holder;
        Response response = new Response() {
            @Override public boolean accept(byte[] frame) {
                if (frame == null || frame.length < 3) return false;
                callback.onFrame(frame.clone());
                if ((frame[1] & 255) != type) return false;
                ManualMeasureProtocol.Reply reply = ManualMeasureProtocol.parse(type, frame);
                if (!reply.ok()) {
                    // 错误帧 / status != 0：明确失败，立即终态。
                    holder.resultFrame = frame.clone();
                    queueManualStop(type);
                    return true;
                }
                // T21：含可判读数据的帧（至少一项有效正值，或带异常体温字段）作为结果候选，
                // 不立即停止/下结论：由静默窗口 SETTLE_MS 收尾（后续帧滑动窗口，以最后一帧为准），
                // 逐项独立判定；全 0 确认/进度帧不是候选，继续等待真实结果或超时。
                if (reply.hasAnyData()) holder.candidate = frame.clone();
                return false;
            }

            @Override public long settleMs() { return ManualMeasureProtocol.SETTLE_MS; }

            @Override public boolean settleReady() { return holder.candidate != null; }

            @Override public void onSettled() {
                if (holder.candidate == null) return;
                holder.resultFrame = holder.candidate;
                queueManualStop(type);
            }

            @Override public void onFailure(String error) {
                holder.failure = error == null ? "响应失败" : error;
                queueManualStop(type);
            }
        };
        int ms = (int) Math.max(1000L, timeoutMs);
        Request request = new Request("立即测量", false, ManualMeasureProtocol.startCommand(type), ms,
                response, null, type, false);
        queue.add(request);
        afterBatch = () -> {
            if (manual == holder) manual = null;
            if (holder.cancelled) callback.onFailure(null, "已取消");
            else if (holder.resultFrame != null) callback.onResult(holder.resultFrame);
            else callback.onFailure(holder.failureFrame,
                    holder.failure == null ? "响应超时" : holder.failure);
        };
        onBatchAborted = () -> {
            if (manual == holder) manual = null;
            callback.onFailure(holder.failureFrame,
                    holder.failure == null ? "连接已断开" : holder.failure);
        };
        next();
        return true;
    }

    /** T17：取消正在进行的同一 type 手动测量；立即排队 0x6A，收尾后回调 onFailure("已取消")。 */
    public boolean cancelManualMeasure(int type) {
        if (manual == null || manual.type != type) return false;
        manual.cancelled = true;
        if (active != null && active.manualType == type && !active.manualStop) {
            main.removeCallbacks(timeout);
            settling = false;
            queueManualStop(type);
            responseDone = true;
            if (writeDone) next();
        }
        return true;
    }

    /** 排队发送停止包；同 type 在防抖窗口内只发送一次。 */
    private void queueManualStop(int type) {
        long now = SystemClock.uptimeMillis();
        if (!ManualMeasureProtocol.shouldSendStop(lastManualStopType, lastManualStopAt, type, now)) return;
        lastManualStopAt = now;
        lastManualStopType = type;
        queue.add(0, new Request("停止测量", false, ManualMeasureProtocol.stopCommand(type), 2000,
                null, null, type, true, Request.PRIORITY_MANUAL_STOP));
    }

    public int syncDone() { return syncDone; }

    public int syncTotal() { return syncTotal; }

    /** Identifier of the most recently started sync batch, used to drop stale partial results. */
    public long lastBatchId() { return lastBatchId; }

    boolean alarmSlotsRejected() { return alarmSlotsRejected; }

    void readAlarmTable(BiConsumer<AlarmTable,Boolean> show) {
        if (state != State.READY) return;
        if (!link.hasSerial()) { show.accept(null,false); return; }
        success = "已检查戒指内置闹钟表";
        AlarmTable[] result = new AlarmTable[1];
        boolean[] answered = {false};
        queueAlarmTableRead("读取内置闹钟表", true, value -> {
            result[0] = value;
            answered[0] = true;
        });
        afterBatch = () -> show.accept(result[0],answered[0]);
        next();
    }

    private void queueAlarmTableRead(String label, boolean allowNoTable, Consumer<AlarmTable> receive) {
        SerialHistory stream = new SerialHistory();
        queue.add(new Request(label,true,AlarmTable.readRequest(),5000,chunk -> {
            for (byte[] frame : stream.feed(chunk)) {
                if ((frame[1] & 255) != AlarmTable.ACTION) continue;
                // A write acknowledgement can precede the requested readback on the same channel.
                if (frame.length >= 7 && frame[6] == 2) continue;
                AlarmTable value = AlarmTable.decode(frame);
                if (value == null && !allowNoTable) continue;
                receive.accept(value);
                return true;
            }
            return false;
        }));
    }

    void saveAlarmTable(AlarmTable displayed, AlarmTable updated) {
        if (state != State.READY) return;
        success = "内置闹钟已保存并读回核对";
        // Add write operations only after a fresh, complete snapshot matches the user's editor.
        queueAlarmTableRead("核对当前内置闹钟", true, current -> {
            if (!displayed.sameAs(current)) throw new IllegalArgumentException("闹钟表已变化或无法读取，请重新打开");
            byte[] frame = updated.writeRequest();
            // Vendor bulk transport sends contiguous slices of a single CRC-protected envelope.
            // 20 bytes fits the default ATT MTU. Every slice waits for its GATT write callback.
            for (int i = 0; i < frame.length; i += 20) {
                byte[] slice = Arrays.copyOfRange(frame,i,Math.min(frame.length,i+20));
                queue.add(new Request("写入内置闹钟",true,slice,5000,null));
            }
            queueAlarmTableRead("读回内置闹钟", false, actual -> {
                if (!updated.sameAs(actual)) throw new IllegalArgumentException("写后回读不一致，保存未确认");
            });
        });
        next();
    }

    public void readGestureMode(Consumer<Integer> done) {
        if (state != State.READY) { done.accept(null); return; }
        Integer[] result = {null};
        success = "已读取手势模式";
        enqueue("读取手势模式", RingTouch.readMode(), 4000, frame -> {
            result[0] = RingTouch.modeFromReply(frame);
            return result[0] != null;
        });
        afterBatch = () -> done.accept(result[0]);
        onBatchAborted = () -> done.accept(null);
        next();
    }

    public void writeGestureMode(int mode, Consumer<Boolean> done) {
        if (state != State.READY) { done.accept(false); return; }
        byte[] target = RingTouch.writeMode(mode);
        boolean[] verified = {false};
        success = "戒指手势模式已核对";
        // Entering event mode uses the same disabled -> event transition as the ring's companion.
        if (mode == RingTouch.EVENT_MODE)
            enqueue("切换手势模式", RingTouch.writeMode(0), 4000, null);
        enqueue("写入手势模式", target, 4000, null);
        enqueue("核对手势模式", RingTouch.readMode(), 4000, frame -> {
            Integer actual = RingTouch.modeFromReply(frame);
            if (actual == null) return false;
            if (actual != mode) throw new IllegalArgumentException("戒指当前模式为 " + actual);
            verified[0] = true;
            return true;
        });
        afterBatch = () -> done.accept(verified[0]);
        onBatchAborted = () -> done.accept(false);
        next();
    }

    void readAlarms(Consumer<List<Alarm>> show) {
        if (state != State.READY) return;
        List<Alarm> slots = new ArrayList<>();
        success = "已读取戒指闹钟";
        for (int i = 0; i < 8; i++) {
            final int slot = i;
            enqueue("读取闹钟槽位 " + (slot + 1), DeviceCommands.readAlarm(slot), 3000, frame -> {
                slots.add(DeviceCommands.decodeAlarm(frame, slot));
                return true;
            });
        }
        afterBatch = () -> show.accept(slots);
        next();
    }

    void saveAlarm(Alarm alarm) {
        if (state != State.READY) return;
        success = "戒指闹钟已保存并读回核对";
        enqueue("保存闹钟槽位 " + (alarm.index + 1), DeviceCommands.saveAlarm(alarm), 3000,
                ack -> {
                    enqueue("读回戒指闹钟",DeviceCommands.readAlarm(alarm.index),3000,frame -> {
                        Alarm actual = DeviceCommands.decodeAlarm(frame,alarm.index);
                        if (actual.enabled != alarm.enabled || actual.hour != alarm.hour
                                || actual.minute != alarm.minute || actual.weekMask != alarm.weekMask)
                            throw new IllegalArgumentException("写后回读不一致，保存未确认");
                        return true;
                    });
                    return true;
                });
        next();
    }

    void readMonitoring(Consumer<EnumMap<Metric, Monitoring>> show) {
        if (state != State.READY) return;
        EnumMap<Metric, Monitoring> settings = new EnumMap<>(Metric.class);
        for (Metric metric : Metric.values()) enqueue("读取" + metric.label + "设置", metric.read(), 3000, frame -> {
            if (!metric.isReply(frame, 1)) return false;
            settings.put(metric, new Monitoring(metric, frame));
            return true;
        });
        success = "已读取监测设置";
        afterBatch = () -> show.accept(settings);
        next();
    }

    void writeMonitoring(Monitoring original, boolean on, int interval) {
        if (state != State.READY) return;
        Metric metric = original.metric;
        enqueue("设置" + metric.label, original.write(on, interval), 3000, frame -> metric.isReply(frame, 2));
        enqueue("核对" + metric.label, metric.read(), 3000, frame -> {
            if (!metric.isReply(frame, 1)) return false;
            Monitoring actual = new Monitoring(metric, frame);
            if (actual.enabled != on) {
                failures.add(metric.label + "开关未生效");
            } else if (original.interval != interval && actual.interval != interval) {
                String value = actual.interval == 0 ? "设备未报告间隔" : "设备返回 " + actual.interval + " " + metric.unit;
                failures.add(metric.label + "间隔未确认（" + value + "）");
            }
            return true;
        });
        success = "已回读确认" + metric.label + "设置";
        next();
    }

    private void enqueue(String label, byte[] packet, int timeoutMs, Response response) {
        enqueue(label, packet, timeoutMs, response, report == null ? null : report.add(label, "command"));
    }

    private void enqueue(String label, byte[] packet, int timeoutMs, Response response, boolean ackOptional) {
        SyncReport.Row row = report == null ? null : report.add(label, "command");
        if (row != null) row.ackOptional = ackOptional;
        enqueue(label, packet, timeoutMs, response, row);
    }

    private void enqueue(String label, byte[] packet, int timeoutMs, Response response, SyncReport.Row row) {
        queue.add(new Request(label, false, packet, timeoutMs, response, row));
    }

    /**
     * T48 高优提醒入队：按 priority 找插入位（同级 FIFO，且不越过队首已排队的更高优先级项，如停止测量包），
     * 出队仍由 next() 按队首顺序 poll，不改变原有 add(0,…) / add 的顺序语义。
     */
    private void enqueueWithPriority(String label, byte[] packet, int timeoutMs, int priority) {
        int index = 0;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i).priority >= priority) index++;
            else break;
        }
        queue.add(index, new Request(label, false, packet, timeoutMs, null, null, 0, false, priority));
    }

    private Request pollFirst() {
        return queue.isEmpty() ? null : queue.remove(0);
    }

    private void next() {
        main.removeCallbacks(timeout);
        if (keepSyncing != null && !keepSyncing.getAsBoolean()) {
            finishBatch("后台采集已停止", false);
            return;
        }
        if (active != null && syncing) syncDone++;
        active = pollFirst();
        if (active != null && !active.serial && active.packet[0] == 72 && todayHasSteps)
            active = pollFirst();
        if (active == null) {
            boolean complete = failures.isEmpty();
            finishBatch(complete ? success : "未完成：" + String.join("、", failures), complete);
            return;
        }
        // T48: 非健康同步批次中的高优提醒帧不切 SYNCING，避免每次震动都让状态在 SYNCING/READY 间抖动。
        if (active.priority == Request.PRIORITY_NORMAL || syncing) {
            status(State.SYNCING, active.label);
        } else {
            android.util.Log.i("T48_BLE", "urgent start label=" + active.label + " prio=" + active.priority
                    + " waitedMs=" + (SystemClock.elapsedRealtime() - active.enqueuedAt)
                    + " remainQueue=" + queue.size());
        }
        writeDone = false;
        settling = false;
        responseDone = active.response == null;
        try {
            if (!link.write(active.serial, active.packet)) {
                abort("蓝牙写入未能开始");
                return;
            }
            main.postDelayed(timeout, active.timeoutMs);
        } catch (SecurityException ex) {
            abort("蓝牙权限已撤销");
        }
    }

    private void finishBatch(String detail, boolean complete) {
        ArrayList<Sample> result = collected;
        Runnable finished = afterBatch;
        SyncReport finishedReport = report;
        reset();
        if (finishedReport != null) {
            finishedReport.finish(complete, detail);
            lastReport = finishedReport;
            android.util.Log.i("Xleaptic", finishedReport.format());
        }
        // T48: 高优提醒未切过 SYNCING 时已是 READY，避免重复回调一次假 READY。
        if (state != State.READY) status(State.READY, detail);
        if (result != null) listener.onSyncResult(result, complete, detail);
        if (finished != null) finished.run();
        if (pendingBatteryRefresh && state == State.READY) readBattery();
    }

    void written() {
        if (active == null) return;
        writeDone = true;
        if (responseDone) next();
    }

    /** arrivalElapsed：该帧在 GATT 回调线程的到帧时刻（SystemClock.elapsedRealtime），不是主线程处理时刻。 */
    void received(boolean serial, byte[] data, long arrivalElapsed) {
        if (!serial && (state == State.READY || state == State.SYNCING)) {
            int event = RingTouch.buttonEvent(data);
            if (event != 0) {
                long gap = lastButtonAt < 0 ? -1 : arrivalElapsed - lastButtonAt;
                lastButtonAt = arrivalElapsed;
                android.util.Log.i("Xleaptic", "ring button event=" + event + " gap=" + gap);
                main.removeCallbacks(finishTaps);
                if (event == 3) holdTapWakeLock();
                touch.accept(event, arrivalElapsed, listener::onGesture);
                if (touch.hasPendingTaps()) scheduleFinishTaps(arrivalElapsed);
                else releaseTapWakeLock();
                return;
            }
            // DeviceNotify 0x73 + TYPE_BATTERY=12【确认】; payload values未抓包确认 → 仅触发 opcode-3 重读.
            if (data.length == 16 && (data[0] & 255) == 0x73 && (data[1] & 255) == 12
                    && RingProtocol.matches(data, 0x73)) {
                android.util.Log.i("Xleaptic", "ring battery notify type=12");
                if (state == State.READY && active == null && queue.isEmpty() && !syncing) readBattery();
                else pendingBatteryRefresh = true;
                return;
            }
        }
        if (active == null || active.serial != serial || responseDone) return;
        if (!serial) {
            if (!RingProtocol.matches(data, active.packet[0] & 255)) return;
            int opcode = active.packet[0] & 255;
            int error = opcode == ManualMeasureProtocol.OPCODE_START ? -1 : RingProtocol.errorCode(data);
            if (error >= 0) {
                if ((active.packet[0] & 255) == 36 && active.packet[1] == 0 && error == 0xee) {
                    alarmSlotsRejected = true;
                    queue.clear();
                    success = "当前戒指使用手机定时闹钟";
                    finishReply(null);
                    return;
                }
                finishReply("戒指错误 " + error);
                return;
            }
        }
        try {
            if (active.response.accept(data)) {
                settling = false;
                finishReply(null);
            } else if (!responseDone && active.response.settleMs() > 0 && active.response.settleReady()) {
                // Quiet window: every extra frame slides it, so multi-frame replies finish as soon
                // as the ring has nothing more to send (instead of waiting for the 20 s timeout).
                settling = true;
                main.removeCallbacks(timeout);
                main.postDelayed(timeout, active.response.settleMs());
            }
        } catch (IllegalArgumentException ex) {
            finishReply("数据格式错误：" + ex.getMessage());
        }
    }

    private void finishReply(String error) {
        if (active == null) return;
        Response response = active.response;
        boolean tolerated = error != null && response != null && response.tolerateFailure();
        if (error != null && response != null) response.onFailure(error);
        if (active.row != null) {
            if (error != null && !tolerated) active.row.fail(error); else active.row.ok();
        }
        if (error != null && !tolerated) {
            failures.add(active.label + "（" + error + "）");
            // The number of implemented alarm slots depends on firmware.
            if (!active.serial && active.packet[0] == 36) queue.clear();
        }
        responseDone = true;
        if (writeDone) next();
    }

    private void onTimeout() {
        if (active == null) return;
        // Quiet window elapsed after the last frame of a multi-frame reply: close it as success.
        if (settling) {
            settling = false;
            if (active.response != null) active.response.onSettled();
            finishReply(null);
            return;
        }
        // Never start another Android GATT operation before the previous write has returned.
        if (!writeDone) abort(active.label + "：蓝牙写入超时");
        // Some firmware applies the clock without sending an acknowledgement.
        else finishReply(!active.serial && active.packet[0] == 1 ? null : "响应超时");
    }
}
