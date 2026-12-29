package io.github.xleaptic;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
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
 * <p>Call switch default is {@code false}, matching original {@code ring_call_reminder_enabled}
 * default {@code Boolean.FALSE}.
 */
final class CallReminderCoordinator {
    private static final String TAG = "XleapticCallReminder";
    private static CallReminderCoordinator instance;

    static CallReminderCoordinator get(Context context) {
        if (instance == null) instance = new CallReminderCoordinator(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final ReminderSettings settings;
    private PhoneStateListener listener;
    private boolean wasRinging;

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
            if (settings.callEnabled()) pushIncoming(phoneNumber);
            else invalidate("reminder disabled while ringing");
        } else {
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
        Log.i(TAG, "call push message=" + display + " ok=" + ok + " phase=" + st);
    }

    private void invalidate(String reason) {
        boolean ringing = wasRinging;
        Log.i(TAG, "invalidate incoming call push: " + reason + " wasRinging=" + ringing);
        wasRinging = false;
        if (ringing) {
            RingSession session = RingSession.get(context);
            RingClient.State st = session.state();
            if (st == RingClient.State.READY || st == RingClient.State.SYNCING) {
                boolean ok = session.client.stopCallVibration();
                Log.i(TAG, "stop call vibration reason=" + reason + " ok=" + ok);
            }
        }
    }
}
