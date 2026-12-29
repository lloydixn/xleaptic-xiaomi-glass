package io.github.xleaptic;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.xleaptic.protocol.DeviceSupport;

/**
 * Per-MAC cache for DIS strings, DeviceSupport(60) bitmap, and charging flag.
 * No DB migration — SharedPreferences only (M1 data layer).
 *
 * DIS fields follow evidence (0x180A / 2A26·2A27·2A28 = firmware / hardware / software),
 * not the plan wording「型号/序列号」which has no matching CommandHandle reads.
 */
final class DeviceInfoStore {
    private final SharedPreferences prefs;

    DeviceInfoStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("device_info", Context.MODE_PRIVATE);
    }

    String firmware(String mac) { return prefs.getString(key("fw", mac), ""); }
    String hardware(String mac) { return prefs.getString(key("hw", mac), ""); }
    String software(String mac) { return prefs.getString(key("sw", mac), ""); }

    void putDis(String mac, String firmware, String hardware, String software) {
        if (mac == null || mac.isEmpty()) return;
        SharedPreferences.Editor edit = prefs.edit();
        if (firmware != null) edit.putString(key("fw", mac), firmware);
        if (hardware != null) edit.putString(key("hw", mac), hardware);
        if (software != null) edit.putString(key("sw", mac), software);
        edit.putLong(key("dis_at", mac), System.currentTimeMillis()).apply();
    }

    void putSupport(String mac, byte[] bitmap) {
        if (mac == null || mac.isEmpty() || bitmap == null) return;
        prefs.edit()
                .putString(key("support", mac), DeviceSupport.toHex(bitmap))
                .putLong(key("support_at", mac), System.currentTimeMillis())
                .apply();
    }

    byte[] support(String mac) {
        return DeviceSupport.fromHex(prefs.getString(key("support", mac), ""));
    }

    boolean charging(String mac) {
        return mac != null && prefs.getBoolean(key("charging", mac), false);
    }

    /** True only after an opcode-3 reply stored a charging flag for this MAC. */
    boolean chargingKnown(String mac) {
        return mac != null && !mac.isEmpty() && prefs.contains(key("charging", mac));
    }

    void putCharging(String mac, boolean charging) {
        if (mac == null || mac.isEmpty()) return;
        prefs.edit().putBoolean(key("charging", mac), charging).apply();
    }

    /** Empty or missing DIS string displays as --. */
    static String versionText(String value) {
        if (value == null) return "--";
        String trimmed = value.trim();
        return trimmed.isEmpty() ? "--" : trimmed;
    }

    /**
     * Charging row value. Unknown (never received) is --, not 否.
     * Known charging shows 是; known not charging shows 否.
     */
    static String chargingText(boolean known, boolean charging) {
        if (!known) return "--";
        return charging ? "是" : "否";
    }

    private static String key(String field, String mac) {
        return field + "." + mac;
    }
}
