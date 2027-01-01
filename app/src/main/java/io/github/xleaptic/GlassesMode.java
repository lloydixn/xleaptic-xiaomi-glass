package io.github.xleaptic;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;

import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 判断是否进入「小米 AI 眼镜专属触控」状态：
 *   1. 手机蓝牙 ACL 已连接小米 AI 眼镜；
 *   2. XiaoLink（wtf.mahdi.glassesconnect）在后台运行，且眼镜会话就绪（心跳）。
 * XiaoLink 的 GlassesService 每 20 秒发送一次 ACTION_SESSION_STATE，状态变化时也会立即发送。
 */
final class GlassesMode {
    static final String ACTION_SESSION_STATE = "wtf.mahdi.glassesconnect.action.SESSION_STATE";
    static final String EXTRA_READY = "ready";
    static final String EXTRA_ADDRESS = "address";
    static final String EXTRA_RECORDING = "recording";
    static final String XIAOLINK_PACKAGE = "wtf.mahdi.glassesconnect";
    static final long FRESH_MS = 60_000L;
    private static final String PREFS = "glasses_mode";
    private static final String KEY_ADDRESS = "address";
    private static GlassesMode instance;

    enum XiaoLinkState { NOT_RUNNING, RUNNING_NOT_READY, READY }

    private final Context context;
    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private boolean registered;
    private boolean aclConnected;
    private String address;
    private long lastHeartbeat = -1L;
    private boolean heartbeatReady;
    private String heartbeatAddress = "";
    private Boolean recording;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (action == null) return;
            boolean changed = false;
            if (ACTION_SESSION_STATE.equals(action)) {
                boolean ready = intent.getBooleanExtra(EXTRA_READY, false);
                String addr = intent.getStringExtra(EXTRA_ADDRESS);
                if (addr == null) addr = "";
                synchronized (GlassesMode.this) {
                    lastHeartbeat = SystemClock.elapsedRealtime();
                    heartbeatReady = ready;
                    heartbeatAddress = addr;
                    // 向后兼容：新版 XiaoLink 会话广播携带 recording（是否录像中）；旧版无该字段时置 null，绝不残留旧值。
                    recording = intent.hasExtra(EXTRA_RECORDING)
                            ? intent.getBooleanExtra(EXTRA_RECORDING, false) : null;
                    if (ready) {
                        if (!addr.isEmpty() && !addr.equalsIgnoreCase(address)) {
                            address = addr.toUpperCase(Locale.ROOT);
                            prefs.edit().putString(KEY_ADDRESS, address).apply();
                        }
                        // 心跳就绪说明 XiaoLink 已连上眼镜；也用于补上开机/重启时错过的 ACL 广播。
                        aclConnected = true;
                    }
                    changed = true;
                }
            } else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                if (state != BluetoothAdapter.STATE_ON) {
                    synchronized (GlassesMode.this) {
                        if (aclConnected) changed = true;
                        aclConnected = false;
                    }
                }
            } else {
                BluetoothDevice device = deviceExtra(intent);
                if (device == null) return;
                synchronized (GlassesMode.this) {
                    if (!matches(device)) return;
                    if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                        aclConnected = true;
                        String mac = addressOf(device);
                        if (mac != null && !mac.equalsIgnoreCase(address)) {
                            address = mac.toUpperCase(Locale.ROOT);
                            prefs.edit().putString(KEY_ADDRESS, address).apply();
                        }
                        changed = true;
                    } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                        aclConnected = false;
                        changed = true;
                    }
                }
            }
            if (changed) notifyListeners();
        }
    };

    private GlassesMode(Context context) {
        this.context = context.getApplicationContext();
        prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        address = prefs.getString(KEY_ADDRESS, "");
        register();
    }

    static synchronized GlassesMode get(Context context) {
        if (instance == null) instance = new GlassesMode(context);
        return instance;
    }

    synchronized void register() {
        if (registered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        filter.addAction(ACTION_SESSION_STATE);
        try {
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            else context.registerReceiver(receiver, filter);
            registered = true;
        } catch (RuntimeException ignored) {}
    }

    @SuppressWarnings("deprecation")
    private static BluetoothDevice deviceExtra(Intent intent) {
        try {
            return Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class)
                    : intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String addressOf(BluetoothDevice device) {
        try {
            return device.getAddress();
        } catch (SecurityException e) {
            return null;
        }
    }

    private static String nameOf(BluetoothDevice device) {
        try {
            return device.getName();
        } catch (SecurityException e) {
            return null;
        }
    }

    private boolean matches(BluetoothDevice device) {
        String mac = addressOf(device);
        if (mac != null && !address.isEmpty() && address.equalsIgnoreCase(mac)) return true;
        return isGlassesName(nameOf(device));
    }

    /** 设备名匹配：兼容国行「小米 AI 眼镜」、国际版 Xiaomi AI Glasses 以及 O95/662D 型号名。 */
    static boolean isGlassesName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT).replace(" ", "").replace("\u00a0", "");
        return n.contains("小米ai眼镜") || n.contains("xiaomiaiglasses")
                || n.contains("mijiaaiglasses") || n.contains("o95") || n.contains("662d");
    }

    void addListener(Runnable listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    void removeListener(Runnable listener) {
        if (listener != null) listeners.remove(listener);
    }

    private void notifyListeners() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException ignored) {}
        }
    }

    synchronized boolean bluetoothConnected() {
        return aclConnected;
    }

    synchronized boolean xiaolinkFresh() {
        return lastHeartbeat >= 0 && SystemClock.elapsedRealtime() - lastHeartbeat <= FRESH_MS;
    }

    synchronized boolean xiaolinkReady() {
        return heartbeatReady && xiaolinkFresh();
    }

    /** 录像状态三态值：true=录像中，false=明确未录像，null=未知（旧版 XiaoLink 未带字段或心跳已过期）。 */
    synchronized Boolean recordingState() {
        if (!xiaolinkFresh()) return null;
        return recording;
    }

    synchronized XiaoLinkState xiaolinkState() {
        if (!xiaolinkFresh()) return XiaoLinkState.NOT_RUNNING;
        return heartbeatReady ? XiaoLinkState.READY : XiaoLinkState.RUNNING_NOT_READY;
    }

    /** 双条件同时成立才进入眼镜专属态。 */
    synchronized boolean active() {
        return aclConnected && xiaolinkReady();
    }

    synchronized String address() {
        return address;
    }

    synchronized String heartbeatAddress() {
        return heartbeatAddress;
    }

    synchronized String xiaolinkLabel() {
        switch (xiaolinkState()) {
            case READY: return "运行中（会话就绪）";
            case RUNNING_NOT_READY: return "运行中（眼镜未就绪）";
            default: return "未运行";
        }
    }
}