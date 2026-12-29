package io.github.xleaptic;

import android.content.Context;

import java.util.Map;

import io.github.xleaptic.ble.RingClient;
import io.github.xleaptic.protocol.ManualMeasureProtocol;

/**
 * T17 代码段：把 UI 段 {@link ManualMeasurePanel.Driver} 接到真实 0x69/0x6A 手动测量协议。
 * 复用 RingSession 的单 RingClient 单队列，先 prepareForUserAction 抢占自动同步，结束后
 * onUserActionFinished 恢复；不新建 RingClient，不主动触发后台同步，不做 DB 迁移。
 */
final class ManualMeasureController implements ManualMeasurePanel.Driver {
    private final RingSession session;
    private final Context context;
    private boolean active;
    private boolean cancelled;
    private int activeType;
    private String activeMetricId;
    private ManualMeasurePanel.Result singleResult;
    private ManualMeasurePanel.OneClickResult oneClickResult;

    ManualMeasureController(RingSession session, Context context) {
        this.session = session;
        this.context = context == null ? null : context.getApplicationContext();
    }

    @Override public void start(String metricId, ManualMeasurePanel.Result result) {
        int type = ManualMeasureProtocol.typeOf(metricId);
        if (type == 0) {
            result.onError(ManualMeasureProtocol.FAIL_MESSAGE);
            return;
        }
        begin(type, metricId, result, null);
    }

    @Override public void startOneClick(ManualMeasurePanel.OneClickResult result) {
        begin(ManualMeasureProtocol.TYPE_ONE_CLICK, null, null, result);
    }

    private void begin(int type, String metricId, ManualMeasurePanel.Result single,
                       ManualMeasurePanel.OneClickResult oneClick) {
        if (active || session.state() != RingClient.State.READY || !session.client.isReady()) {
            if (single != null) single.onError(ManualMeasureProtocol.FAIL_MESSAGE);
            if (oneClick != null) oneClick.onError(ManualMeasureProtocol.FAIL_MESSAGE);
            return;
        }
        try {
            session.beginManualMeasureAction();
        } catch (RuntimeException ex) {
            if (single != null) single.onError(ManualMeasureProtocol.FAIL_MESSAGE);
            if (oneClick != null) oneClick.onError(ManualMeasureProtocol.FAIL_MESSAGE);
            return;
        }
        active = true;
        cancelled = false;
        activeType = type;
        activeMetricId = metricId;
        singleResult = single;
        oneClickResult = oneClick;
        boolean started = false;
        try {
            started = session.client.startManualMeasure(type, ManualMeasureProtocol.DEFAULT_TIMEOUT_MS,
                    new RingClient.ManualMeasureCallback() {
                        @Override public void onFrame(byte[] frame) {
                            ManualMeasureLog.frame(context, type, frame);
                        }

                        @Override public void onResult(byte[] frame) {
                            complete(type, true, frame, null);
                        }

                        @Override public void onFailure(byte[] frame, String error) {
                            complete(type, false, frame, error);
                        }
                    });
        } catch (RuntimeException ex) {
            started = false;
        }
        if (!started) {
            ManualMeasurePanel.Result singleFailed = singleResult;
            ManualMeasurePanel.OneClickResult oneClickFailed = oneClickResult;
            active = false;
            activeType = 0;
            activeMetricId = null;
            singleResult = null;
            oneClickResult = null;
            session.endManualMeasureAction();
            if (singleFailed != null) singleFailed.onError(ManualMeasureProtocol.FAIL_MESSAGE);
            if (oneClickFailed != null) oneClickFailed.onError(ManualMeasureProtocol.FAIL_MESSAGE);
        }
    }

    @Override public void stop(String metricId) {
        if (!active) return;
        cancelled = true;
        boolean accepted = session.client.cancelManualMeasure(activeType);
        if (!accepted) complete(activeType, false, null, "已取消");
    }

    private void complete(int type, boolean gotFrame, byte[] frame, String error) {
        if (!active || activeType != type) return;
        boolean wasCancelled = cancelled;
        ManualMeasurePanel.Result single = singleResult;
        ManualMeasurePanel.OneClickResult oneClick = oneClickResult;
        String metricId = activeMetricId;
        active = false;
        cancelled = false;
        activeType = 0;
        activeMetricId = null;
        singleResult = null;
        oneClickResult = null;
        try {
            if (wasCancelled) return;
            if (!gotFrame || frame == null) {
                ManualMeasureLog.failure(context, type, -1,
                        error == null || error.isEmpty() ? ManualMeasureProtocol.FAIL_MESSAGE : error, null);
                deliverError(single, oneClick);
                return;
            }
            ManualMeasureProtocol.Reply reply = ManualMeasureProtocol.parse(type, frame);
            Integer rawTemperature = (type == ManualMeasureProtocol.TYPE_TEMPERATURE
                    || type == ManualMeasureProtocol.TYPE_ONE_CLICK) && reply.rawTemperature > 0
                    ? reply.rawTemperature : null;
            if (!reply.ok()) {
                ManualMeasureLog.failure(context, type, reply.status, reply.failure, frame, rawTemperature);
                deliverError(single, oneClick);
                return;
            }
            if (!reply.hasRealValues()) {
                // T21：逐项独立——只有「整帧没有任何有效正值」时才整帧判失败。
                // 0 值（进度/确认帧）不作成功；体温换算越界（编码未确认，按「不猜」）只剔除体温项，
                // 不连带同帧心率/HRV/压力等有效指标；原始帧与 rawTemperature 由 ManualMeasureLog 完整记录。
                String reason = reply.temperatureAbnormal
                        ? "temperature-out-of-range raw=" + reply.rawTemperature
                        : "zero-values";
                ManualMeasureLog.failure(context, type, reply.status, reason, frame, rawTemperature);
                deliverError(single, oneClick);
                return;
            }
            // 至少一项有效值：记录逐项有效项；valid values 只含有效正值，缺失项由状态模型逐项判失败。
            ManualMeasureLog.success(context, type, reply, frame);
            if (single != null) {
                Double value = reply.values.get(metricId);
                if (value == null) single.onError(ManualMeasureProtocol.FAIL_MESSAGE);
                else single.onValue(value);
            } else if (oneClick != null) {
                Map<String, Double> values = reply.values;
                oneClick.onValues(values);
            }
        } finally {
            session.endManualMeasureAction();
        }
    }

    private static void deliverError(ManualMeasurePanel.Result single,
                                     ManualMeasurePanel.OneClickResult oneClick) {
        if (single != null) single.onError(ManualMeasureProtocol.FAIL_MESSAGE);
        if (oneClick != null) oneClick.onError(ManualMeasureProtocol.FAIL_MESSAGE);
    }
}