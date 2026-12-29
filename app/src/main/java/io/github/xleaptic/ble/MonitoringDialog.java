package io.github.xleaptic.ble;

import android.app.Activity;

import io.github.xleaptic.MonitoringSettingsDialog;

/** 监测项目弹窗入口；具体 UI 与校验在 {@link MonitoringSettingsDialog}（T12 已确认预览）。 */
public final class MonitoringDialog {
    private MonitoringDialog() {}

    public static void show(Activity activity, RingClient ring) {
        long connection = ring.readyConnection();
        if (connection < 0) return;
        ring.readMonitoring(settings -> {
            if (activity.isFinishing() || activity.isDestroyed() || ring.readyConnection() != connection) return;
            MonitoringSettingsDialog.show(activity, settings,
                    () -> ring.readyConnection() == connection,
                    (item, enabled, interval) -> ring.writeMonitoring(item, enabled, interval));
        });
    }
}