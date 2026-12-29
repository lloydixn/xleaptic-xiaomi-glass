package io.github.xleaptic;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** T17 UI 段/代码段：手动测量状态模型（逐项点亮 / 取消 / 失败重试 / 一键多指标）。 */
public class ManualMeasureTest {

    @Test public void oneClickOrderFollowsConfirmedProtocolTypes() {
        assertEquals(Arrays.asList(HealthMetrics.HEART_RATE, HealthMetrics.HRV,
                HealthMetrics.PRESSURE, HealthMetrics.TEMPERATURE), ManualMeasure.ONE_CLICK_ORDER);
        for (String id : ManualMeasure.ONE_CLICK_ORDER) assertTrue(ManualMeasure.measurable(id));
        assertTrue(ManualMeasure.measurable(HealthMetrics.SPO2));
        assertFalse(ManualMeasure.measurable(HealthMetrics.SLEEP));
        assertFalse(ManualMeasure.measurable(HealthMetrics.STEPS));
        assertFalse(ManualMeasure.measurable(null));
    }

    @Test public void resultValuesAlwaysCarryTheirUnit() {
        assertEquals("72 bpm", ManualMeasure.valueText(HealthMetrics.HEART_RATE, 72));
        assertEquals("45.5 ms", ManualMeasure.valueText(HealthMetrics.HRV, 45.5));
        assertEquals("98 %", ManualMeasure.valueText(HealthMetrics.SPO2, 98));
        assertEquals("36.5 °C", ManualMeasure.valueText(HealthMetrics.TEMPERATURE, 36.5));
        assertEquals("42 分", ManualMeasure.valueText(HealthMetrics.PRESSURE, 42));
    }

    @Test public void beginNextLightsOneItemAtATimeInOrder() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        assertEquals(4, session.total());
        ManualMeasure.Item first = session.beginNext();
        assertEquals(HealthMetrics.HEART_RATE, first.metricId);
        assertEquals(ManualMeasure.Stage.MEASURING, first.stage);
        assertTrue(session.running());
        assertNull(session.beginNext());
        assertNull(session.begin(HealthMetrics.SPO2));
    }

    @Test public void failureDoesNotBlockTheNextItem() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        ManualMeasure.Item first = session.beginNext();
        session.fail(first.metricId, "测量协议尚未接入");
        assertEquals(ManualMeasure.Stage.FAILED, first.stage);
        assertFalse(session.running());
        assertEquals("测量协议尚未接入", ManualMeasure.statusText(first));
        ManualMeasure.Item next = session.beginNext();
        assertEquals(HealthMetrics.HRV, next.metricId);
        assertEquals("已完成 0/4", session.progressText());
    }

    @Test public void successStoresValueAndProgressCountsDone() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        ManualMeasure.Item first = session.beginNext();
        session.succeed(first.metricId, 72);
        assertEquals(ManualMeasure.Stage.DONE, first.stage);
        assertEquals("72 bpm", ManualMeasure.statusText(first));
        assertEquals(1, session.doneCount());
        assertEquals("已完成 1/4", session.progressText());
        assertFalse(session.finished());
    }

    @Test public void cancelStopsRunningAndKeepsFinishedItems() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        ManualMeasure.Item first = session.beginNext();
        session.succeed(first.metricId, 72);
        ManualMeasure.Item second = session.beginNext();
        session.cancel();
        assertNull(session.current());
        assertFalse(session.running());
        assertEquals(ManualMeasure.Stage.DONE, first.stage);
        assertEquals(ManualMeasure.Stage.CANCELLED, second.stage);
        assertTrue(session.finished());
        assertTrue(session.hasRetryable());
        assertEquals("已取消", ManualMeasure.statusText(second));
    }

    @Test public void retryResetsFailedOrCancelledItemsOnly() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        ManualMeasure.Item first = session.beginNext();
        session.fail(first.metricId, "响应超时");
        assertTrue(session.retry(first.metricId));
        assertEquals(ManualMeasure.Stage.PENDING, first.stage);
        assertEquals("", first.error);
        assertEquals("待测", ManualMeasure.statusText(first));

        ManualMeasure.Item second = session.beginNext();
        session.succeed(second.metricId, 98);
        assertFalse(session.retry(second.metricId));
        assertEquals(ManualMeasure.Stage.DONE, second.stage);
        assertFalse(session.retry("unknown"));
    }

    @Test public void lateResultAfterCancelIsIgnored() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        ManualMeasure.Item first = session.beginNext();
        session.cancel();
        session.succeed(first.metricId, 72);
        session.fail(first.metricId, "迟到");
        assertEquals(ManualMeasure.Stage.CANCELLED, first.stage);
        assertEquals(0, session.doneCount());
    }

    @Test public void singleSessionHoldsExactlyOneItem() {
        ManualMeasure.Session session = ManualMeasure.Session.single(HealthMetrics.HRV);
        assertEquals(1, session.total());
        assertEquals(HealthMetrics.HRV, session.items().get(0).metricId);
        assertEquals(Collections.singletonList(HealthMetrics.HRV),
                Collections.singletonList(session.pending().metricId));
        session.beginNext();
        session.succeed(HealthMetrics.HRV, 45);
        assertTrue(session.finished());
        assertEquals("已完成 1/1", session.progressText());
    }

    @Test public void oneClickSuccessFillsAllConfirmedMetricsAtOnce() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        session.beginNext();
        Map<String, Double> values = new HashMap<>();
        values.put(HealthMetrics.HEART_RATE, 72.0);
        values.put(HealthMetrics.HRV, 45.0);
        values.put(HealthMetrics.PRESSURE, 42.0);
        values.put(HealthMetrics.TEMPERATURE, 36.5);
        session.succeedAll(values);
        assertTrue(session.finished());
        assertEquals(4, session.doneCount());
        assertEquals("已完成 4/4", session.progressText());
        assertEquals("72 bpm", ManualMeasure.statusText(session.item(HealthMetrics.HEART_RATE)));
        assertEquals("45 ms", ManualMeasure.statusText(session.item(HealthMetrics.HRV)));
        assertEquals("42 分", ManualMeasure.statusText(session.item(HealthMetrics.PRESSURE)));
        assertEquals("36.5 °C", ManualMeasure.statusText(session.item(HealthMetrics.TEMPERATURE)));
    }

    @Test public void oneClickFailureMarksAllPendingItemsFailedWithExactMessage() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        session.beginNext();
        session.failAll("测量失败请重试");
        assertTrue(session.finished());
        assertFalse(session.running());
        assertEquals(0, session.doneCount());
        assertTrue(session.hasRetryable());
        for (ManualMeasure.Item item : session.items()) {
            assertEquals(ManualMeasure.Stage.FAILED, item.stage);
            assertEquals("测量失败请重试", ManualMeasure.statusText(item));
        }
    }

    @Test public void zeroValueIsNeverStoredAsSuccess() {
        ManualMeasure.Session single = ManualMeasure.Session.single(HealthMetrics.HEART_RATE);
        single.beginNext();
        single.succeed(HealthMetrics.HEART_RATE, 0);
        assertEquals(ManualMeasure.Stage.FAILED, single.item(HealthMetrics.HEART_RATE).stage);
        assertEquals("测量失败请重试", ManualMeasure.statusText(single.item(HealthMetrics.HEART_RATE)));

        ManualMeasure.Session one = ManualMeasure.Session.oneClick();
        one.beginNext();
        Map<String, Double> values = new HashMap<>();
        values.put(HealthMetrics.HEART_RATE, 72.0);
        values.put(HealthMetrics.HRV, 0.0);
        values.put(HealthMetrics.PRESSURE, 0.0);
        values.put(HealthMetrics.TEMPERATURE, 0.0);
        one.succeedAll(values);
        assertEquals(ManualMeasure.Stage.DONE, one.item(HealthMetrics.HEART_RATE).stage);
        assertEquals(ManualMeasure.Stage.FAILED, one.item(HealthMetrics.HRV).stage);
        assertEquals(ManualMeasure.Stage.FAILED, one.item(HealthMetrics.PRESSURE).stage);
        assertEquals(ManualMeasure.Stage.FAILED, one.item(HealthMetrics.TEMPERATURE).stage);
        assertEquals(1, one.doneCount());
        assertEquals(0.0, one.item(HealthMetrics.HRV).value, 0.0001);
    }

    @Test public void oneClickSuccessMarksMissingMetricFailedWithoutGuessing() {
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        session.beginNext();
        Map<String, Double> values = new HashMap<>();
        values.put(HealthMetrics.HEART_RATE, 72.0);
        session.succeedAll(values);
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.HEART_RATE).stage);
        assertEquals(ManualMeasure.Stage.FAILED, session.item(HealthMetrics.HRV).stage);
        assertEquals(ManualMeasure.Stage.FAILED, session.item(HealthMetrics.PRESSURE).stage);
        assertEquals(ManualMeasure.Stage.FAILED, session.item(HealthMetrics.TEMPERATURE).stage);
    }

    @Test public void oneClickAbnormalTemperatureFailsOnlyTheTemperatureItem() {
        // raw=36 → 3.6 °C，不在原版 (20, 50)，仅体温项失败；心率/HRV/压力仍成功。
        byte[] frame = io.github.xleaptic.protocol.RingProtocol.command(0x69, 12, 0, 72, 45, 42, 0, 0, 36, 0, 0);
        io.github.xleaptic.protocol.ManualMeasureProtocol.Reply reply =
                io.github.xleaptic.protocol.ManualMeasureProtocol.parse(12, frame);
        assertTrue(reply.hasRealValues());
        assertFalse(reply.temperatureAbnormal);
        assertEquals(23.6, reply.values.get("temperature"), 0.001);
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        session.beginNext();
        session.succeedAll(reply.values);
        assertTrue(session.finished());
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.HEART_RATE).stage);
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.HRV).stage);
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.PRESSURE).stage);
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.TEMPERATURE).stage);
        assertEquals("23.6 °C", ManualMeasure.statusText(session.item(HealthMetrics.TEMPERATURE)));
        assertEquals(4, session.doneCount());
        assertEquals("已完成 4/4", session.progressText());
        assertEquals("72 bpm", ManualMeasure.statusText(session.item(HealthMetrics.HEART_RATE)));
        assertEquals("45 ms", ManualMeasure.statusText(session.item(HealthMetrics.HRV)));
        assertEquals("42 分", ManualMeasure.statusText(session.item(HealthMetrics.PRESSURE)));
        assertFalse(session.hasRetryable());
    }

    @Test public void oneClickRaw250TemperatureSucceedsAsTwentyFiveCelsius() {
        byte[] frame = io.github.xleaptic.protocol.RingProtocol.command(0x69, 12, 0, 84, 38, 37, 0, 0, 250, 0, 0);
        io.github.xleaptic.protocol.ManualMeasureProtocol.Reply reply =
                io.github.xleaptic.protocol.ManualMeasureProtocol.parse(12, frame);
        assertFalse(reply.temperatureAbnormal);
        assertEquals(45.0, reply.values.get("temperature"), 0.001);
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        session.beginNext();
        session.succeedAll(reply.values);
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.TEMPERATURE).stage);
        assertEquals(4, session.doneCount());
    }

    @Test public void oneClickPartialValuesRestoreValidItemsIndependently() {
        // T21（golden）：type12 帧 690C004800000000FA000000000000B7（仅心率 72 有效，HRV/压力为 0，体温 raw=250 异常）。
        // 逐项独立：有效心率恢复真实值；HRV/压力为 0 各自失败；体温异常单项失败；不再整帧全失败。
        byte[] frame = io.github.xleaptic.protocol.RingProtocol.command(0x69, 12, 0, 72, 0, 0, 0, 0, 250, 0, 0);
        io.github.xleaptic.protocol.ManualMeasureProtocol.Reply reply =
                io.github.xleaptic.protocol.ManualMeasureProtocol.parse(12, frame);
        assertTrue(reply.hasRealValues());
        assertEquals("heart_rate,temperature", reply.validKeys());
        ManualMeasure.Session session = ManualMeasure.Session.oneClick();
        session.beginNext();
        session.succeedAll(reply.values);
        assertTrue(session.finished());
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.HEART_RATE).stage);
        assertEquals("72 bpm", ManualMeasure.statusText(session.item(HealthMetrics.HEART_RATE)));
        assertEquals(ManualMeasure.Stage.FAILED, session.item(HealthMetrics.HRV).stage);
        assertEquals(ManualMeasure.Stage.FAILED, session.item(HealthMetrics.PRESSURE).stage);
        assertEquals(ManualMeasure.Stage.DONE, session.item(HealthMetrics.TEMPERATURE).stage);
        assertEquals("测量失败请重试", ManualMeasure.statusText(session.item(HealthMetrics.HRV)));
        assertEquals("测量失败请重试", ManualMeasure.statusText(session.item(HealthMetrics.PRESSURE)));
        assertEquals(2, session.doneCount());
        assertEquals("已完成 2/4", session.progressText());
        assertTrue(session.hasRetryable());

        // 心率 72 + 压力 42 有效，HRV 0，体温异常 → 两项恢复，另两项单项失败。
        byte[] frame2 = io.github.xleaptic.protocol.RingProtocol.command(0x69, 12, 0, 72, 0, 42, 0, 0, 250, 0, 0);
        io.github.xleaptic.protocol.ManualMeasureProtocol.Reply reply2 =
                io.github.xleaptic.protocol.ManualMeasureProtocol.parse(12, frame2);
        ManualMeasure.Session session2 = ManualMeasure.Session.oneClick();
        session2.beginNext();
        session2.succeedAll(reply2.values);
        assertTrue(session2.finished());
        assertEquals("72 bpm", ManualMeasure.statusText(session2.item(HealthMetrics.HEART_RATE)));
        assertEquals("42 分", ManualMeasure.statusText(session2.item(HealthMetrics.PRESSURE)));
        assertEquals(ManualMeasure.Stage.FAILED, session2.item(HealthMetrics.HRV).stage);
        assertEquals(ManualMeasure.Stage.DONE, session2.item(HealthMetrics.TEMPERATURE).stage);
        assertEquals(3, session2.doneCount());
        assertEquals("已完成 3/4", session2.progressText());
    }
}
