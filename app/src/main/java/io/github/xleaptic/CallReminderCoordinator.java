package io.github.xleaptic;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyManager;
import android.util.Log;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.ReminderProtocol;

/**
 * Port of RingBleCallReminderCoordinator.
 *
 * <p>T37 root-cause fix: T36 called {@code warmAncs()} then {@code pushReminder()} separately.
 * {@code warmAncs→next()} set {@code State.SYNCING}, then {@code pushReminder} required
 * {@code READY} and returned false — opcode-114 frames never sent, so the ring did not vibrate.
 * Now uses {@link RingClient#pushIncomingCall} which enqueues ANCS + 114 in one shot.
 *
 * <p>T48: 停震走 RingClient 高优通道（自动清空未发来电帧后插队首）；OFFHOOK/IDLE 支持近期响铃兜底与断线后
 * 重连补发 stop；保留主线程 PhoneStateListener 与 RingClient 单线程队列模型一致。日志不再输出手机号明文。
 */
final class CallReminderCoordinator {
    private static final String TAG = "XleapticCallReminder";
    private static final String T48_TAG = "T48_CALL";
    /** 距最近一次 RINGING 超过该时长后不再做停震兜底（ms）。 */
    private static final long STOP_GRACE_AFTER_RING_MS = 60_000L;

    private static CallReminderCoordinator instance;

    static CallReminderCoordinator get(Context context) {
        if (instance == null) instance = new CallReminderCoordinator(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final ReminderSettings settings;
    private PhoneStateListener listener;
    private boolean wasRinging;
    private boolean pendingStop;
    private long lastRingingAtElapsed = -1L;

    private CallReminderCoordinator(Context context) {
        this.context = context;
        this.settings = new ReminderSettings(context);
    }

    boolean hasPhonePermission() {
        return context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    boolean callEnabled() { return settings.callEnabled(); }

    void onSessionReady() {
        // 若在 OFFHOOK/IDLE 停震时恰逢断连，重连 READY 后先补发一次停震清场（绝不补发来电震动）。
        if (pendingStop) {
            pendingStop = false;
            lastRingingAtElapsed = -1L;
            RingSession session = RingSession.get(context);
            boolean ok = session.client.stopCallVibration();
            Log.i(T48_TAG, "resend pending stop on READY ok=" + ok);
        }
        if (settings.callEnabled()) registerIfNeeded();
    }

    void onSessionEnded() {
        invalidate("ring session ended");
        unregister();
    }

    void applyEnabled(boolean enabled) {
        settings.setCallEnabled(enabled);
        if (enabled) registerIfNeeded();
        else {
            invalidate("reminder disabled");
            unregister();
        }
    }

    private void registerIfNeeded() {
        if (!settings.callEnabled()) return;
        if (!hasPhonePermission()) {
            Log.w(TAG, "skip phone listener: READ_PHONE_STATE not granted");
            return;
        }
        if (listener != null) return;
        TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) return;

        PhoneStateListener phoneListener;
        if (Build.VERSION.SDK_INT >= 31) {
            phoneListener = new PhoneStateListener(context.getMainExecutor()) {
                @Override public void onCallStateChanged(int state, String phoneNumber) {
                    onCallState(state, phoneNumber);
                }
            };
        } else {
            phoneListener = new PhoneStateListener() {
                @Override public void onCallStateChanged(int state, String phoneNumber) {
                    onCallState(state, phoneNumber);
                }
            };
        }
        tm.listen(phoneListener, PhoneStateListener.LISTEN_CALL_STATE);
        listener = phoneListener;
        Log.i(TAG, "phone state listener registered");
    }

    private void onCallState(int state, String phoneNumber) {
        Log.i(TAG, "onCallStateChanged state=" + state);
        if (state == TelephonyManager.CALL_STATE_RINGING) {
            lastRingingAtElapsed = SystemClock.elapsedRealtime();
            if (settings.callEnabled()) pushIncoming(phoneNumber);
            else invalidate("reminder disabled while ringing");
        } else {
            // OFFHOOK（接听/拨号/通话中）与 IDLE（挂断/拒接）均走停震，含近期响铃兜底。
            invalidate("call state=" + state);
        }
    }

    private void unregister() {
        if (listener == null) return;
        TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm != null) tm.listen(listener, PhoneStateListener.LISTEN_NONE);
        listener = null;
        Log.i(TAG, "phone state listener unregistered");
    }

    private void pushIncoming(String phoneNumber) {
        RingSession session = RingSession.get(context);
        RingClient.State st = session.state();
        // Allow READY or SYNCING so a just-started ANCS write does not block (T37).
        // Still skip IDLE/CONNECTING/SCANNING.
        if (st != RingClient.State.READY && st != RingClient.State.SYNCING) {
            Log.w(TAG, "skip call push: ring not connected phase=" + st);
            return;
        }
        if (wasRinging) {
            Log.d(TAG, "skip duplicate ringing callback");
            return;
        }
        wasRinging = true;
        String display = ReminderProtocol.callDisplayText(phoneNumber);
        boolean ok = session.client.pushIncomingCall(display);
        // 脱敏：不打印手机号明文，仅记录号码位数。
        Log.i(T48_TAG, "call push numLen=" + (phoneNumber == null ? 0 : phoneNumber.length())
                + " ok=" + ok + " phase=" + st);
    }

    private void invalidate(String reason) {
        boolean ringing = wasRinging;
        long now = SystemClock.elapsedRealtime();
        boolean recentRing = lastRingingAtElapsed >= 0 && now - lastRingingAtElapsed < STOP_GRACE_AFTER_RING_MS;
        wasRinging = false;
        if (!ringing && !recentRing && !pendingStop) return;

        RingSession session = RingSession.get(context);
        RingClient.State st = session.state();
        if (st == RingClient.State.READY || st == RingClient.State.SYNCING) {
            boolean ok = session.client.stopCallVibration();
            pendingStop = !ok;
            lastRingingAtElapsed = -1L;
            Log.i(T48_TAG, "stop call vibration reason=" + reason + " ok=" + ok + " phase=" + st);
        } else {
            // 非就绪态不丢停震意图，记下 pendingStop 等 onSessionReady 补发。
            pendingStop = true;
            Log.w(T48_TAG, "defer stop vibration until READY reason=" + reason + " phase=" + st);
        }
    }
}
