package io.github.xleaptic.protocol;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** T17/T18/T19/T21 代码段：0x69/0x6A 手动测量协议帧、应答解析与逐项独立判定。 */
public class ManualMeasureProtocolTest {

    @Test public void startAndStopFramesFollowVendorPayload() {
        for (int type : new int[]{1, 3, 8, 10, 11, 12}) {
            byte[] start = ManualMeasureProtocol.startCommand(type);
            int param = type >= 3 && type != 10 ? 0x25 : 0;
            assertEquals(16, start.length);
            assertEquals(0x69, start[0] & 255);
            assertArrayEquals(new byte[]{(byte) type, (byte) param, 0},
                    new byte[]{start[1], start[2], start[3]});
            assertTrue(RingProtocol.matches(start, 0x69));

            byte[] stop = ManualMeasureProtocol.stopCommand(type);
            assertEquals(0x6A, stop[0] & 255);
            assertArrayEquals(new byte[]{(byte) type, 0, 0}, new byte[]{stop[1], stop[2], stop[3]});
            assertTrue(RingProtocol.matches(stop, 0x6A));
        }
    }

    @Test public void goldenFramesMatchConfirmedHex() {
        assertEquals("6901000000000000000000000000006A",
                ManualMeasureProtocol.hex(ManualMeasureProtocol.startCommand(1)));
        assertEquals("69032500000000000000000000000091",
                ManualMeasureProtocol.hex(ManualMeasureProtocol.startCommand(3)));
        assertEquals("690A0000000000000000000000000073",
                ManualMeasureProtocol.hex(ManualMeasureProtocol.startCommand(10)));
        assertEquals("690C250000000000000000000000009A",
                ManualMeasureProtocol.hex(ManualMeasureProtocol.startCommand(12)));
        assertEquals("6A01000000000000000000000000006B",
                ManualMeasureProtocol.hex(ManualMeasureProtocol.stopCommand(1)));
        assertEquals("6A0C0000000000000000000000000076",
                ManualMeasureProtocol.hex(ManualMeasureProtocol.stopCommand(12)));

        byte[] zeroHeart = hex("6901000000000000000000000000006A");
        byte[] heart72 = hex("690100480000000000000000000000B2");
        byte[] oneZero = hex("690C0000000000000000000000000075");
        byte[] onePartial = hex("690C00480000000000000000000000BD");
        byte[] oneFinal = hex("690C00482D2A0000FA0000000000000E");
        byte[] failed = hex("690103480000000000000000000000B5");
        byte[] error = hex("E9010048000000000000000000000032");

        // 全 0 确认/进度帧：不是结果帧（无有效值、非异常），继续等待后续帧或超时。
        assertFalse(ManualMeasureProtocol.isTerminalFrame(1, zeroHeart));
        assertTrue(ManualMeasureProtocol.parse(1, zeroHeart).ok());
        assertFalse(ManualMeasureProtocol.parse(1, zeroHeart).hasRealValues());
        assertFalse(ManualMeasureProtocol.parse(1, zeroHeart).hasAnyData());
        assertTrue(ManualMeasureProtocol.parse(1, zeroHeart).values.isEmpty());

        assertTrue(ManualMeasureProtocol.isTerminalFrame(1, heart72));
        assertTrue(ManualMeasureProtocol.parse(1, heart72).hasRealValues());
        assertEquals(72.0, ManualMeasureProtocol.parse(1, heart72).values.get("heart_rate"), 0.001);

        assertFalse(ManualMeasureProtocol.isTerminalFrame(12, oneZero));
        assertTrue(ManualMeasureProtocol.parse(12, oneZero).values.isEmpty());
        // T21 golden：部分有效帧（仅心率 72，其余 0）是结果候选帧——逐项独立，
        // 有效项照常给出真实值，0 值项各自失败，不再因同帧有 0 就整帧失败/无限等待。
        assertTrue(ManualMeasureProtocol.isTerminalFrame(12, onePartial));
        ManualMeasureProtocol.Reply partial = ManualMeasureProtocol.parse(12, onePartial);
        assertTrue(partial.hasRealValues());
        assertTrue(partial.hasAnyData());
        assertEquals(72.0, partial.values.get("heart_rate"), 0.001);
        assertEquals(1, partial.values.size());
        assertFalse(partial.values.containsKey("hrv"));
        assertFalse(partial.values.containsKey("pressure"));
        assertFalse(partial.values.containsKey("temperature"));
        assertFalse(partial.temperatureAbnormal);

        assertTrue(ManualMeasureProtocol.isTerminalFrame(12, oneFinal));
        ManualMeasureProtocol.Reply one = ManualMeasureProtocol.parse(12, oneFinal);
        assertTrue(one.hasRealValues());
        assertEquals(72.0, one.values.get("heart_rate"), 0.001);
        assertEquals(45.0, one.values.get("hrv"), 0.001);
        assertEquals(42.0, one.values.get("pressure"), 0.001);
        // 原版 RingBleHealthHostPayload.t：raw/10。p[7]=0xFA=250 → 25.0 °C，落在原版 (20, 50) 内。
        assertEquals(250, one.rawTemperature);
        assertFalse(one.temperatureAbnormal);
        assertEquals(4, one.values.size());
        assertEquals(45.0, one.values.get("temperature"), 0.001);
        assertEquals("heart_rate,hrv,pressure,temperature", one.validKeys());

        assertTrue(ManualMeasureProtocol.isTerminalFrame(1, failed));
        assertFalse(ManualMeasureProtocol.parse(1, failed).ok());
        assertTrue(ManualMeasureProtocol.isTerminalFrame(1, error));
        assertFalse(ManualMeasureProtocol.parse(1, error).ok());
    }

    private static byte[] hex(String text) {
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    @Test public void metricIdsMapToConfirmedSingleTypes() {
        assertEquals(1, ManualMeasureProtocol.typeOf("heart_rate"));
        assertEquals(3, ManualMeasureProtocol.typeOf("spo2"));
        assertEquals(8, ManualMeasureProtocol.typeOf("pressure"));
        assertEquals(10, ManualMeasureProtocol.typeOf("hrv"));
        assertEquals(11, ManualMeasureProtocol.typeOf("temperature"));
        assertEquals(0, ManualMeasureProtocol.typeOf("sleep"));
        assertEquals(0, ManualMeasureProtocol.typeOf(null));
        assertTrue(ManualMeasureProtocol.validType(12));
        assertFalse(ManualMeasureProtocol.validType(2));
    }

    @Test public void parsesSingleMetricReplies() {
        ManualMeasureProtocol.Reply heart = ManualMeasureProtocol.parse(1,
                RingProtocol.command(0x69, 1, 0, 72));
        assertTrue(heart.ok());
        assertEquals(72.0, heart.values.get("heart_rate"), 0.001);
        assertFalse(heart.values.containsKey("spo2"));

        ManualMeasureProtocol.Reply spo2 = ManualMeasureProtocol.parse(3,
                RingProtocol.command(0x69, 3, 0, 98));
        assertTrue(spo2.ok());
        assertEquals(98.0, spo2.values.get("spo2"), 0.001);

        ManualMeasureProtocol.Reply pressure = ManualMeasureProtocol.parse(8,
                RingProtocol.command(0x69, 8, 0, 42));
        assertTrue(pressure.ok());
        assertEquals(42.0, pressure.values.get("pressure"), 0.001);

        // T21：单项 0 值不是有效结果、不作为成功值。
        for (int type : new int[]{1, 3, 8}) {
            ManualMeasureProtocol.Reply zero = ManualMeasureProtocol.parse(type,
                    RingProtocol.command(0x69, type, 0, 0));
            assertTrue(zero.ok());
            assertTrue(zero.values.isEmpty());
            assertFalse(zero.hasRealValues());
            assertFalse(zero.hasAnyData());
            assertFalse(ManualMeasureProtocol.isTerminalFrame(type,
                    RingProtocol.command(0x69, type, 0, 0)));
        }
    }

    @Test public void hrvUsesLowHighMergeRule() {
        assertEquals(45.0, ManualMeasureProtocol.parse(10,
                RingProtocol.command(0x69, 10, 0, 45)).values.get("hrv"), 0.001);
        assertEquals(1.0, ManualMeasureProtocol.parse(10,
                RingProtocol.command(0x69, 10, 0, 0, 1)).values.get("hrv"), 0.001);
        // T21：合并后 >255 归零 → 0 值不进入 values、不是成功值。
        ManualMeasureProtocol.Reply overflow = ManualMeasureProtocol.parse(10,
                RingProtocol.command(0x69, 10, 0, 10, 1));
        assertTrue(overflow.ok());
        assertFalse(overflow.values.containsKey("hrv"));
        assertFalse(overflow.hasRealValues());
        assertFalse(overflow.hasAnyData());
    }

    @Test public void temperatureStoresRawValueAndDividesByTen() {
        // 原版手动测温：raw=250 → 25.0 °C，原版 k0 接受 20 < 值 < 50。
        ManualMeasureProtocol.Reply temp = ManualMeasureProtocol.parse(11,
                RingProtocol.command(0x69, 11, 0, 250));
        assertTrue(temp.ok());
        assertEquals(250, temp.rawTemperature);
        assertFalse(temp.temperatureAbnormal);
        assertEquals(45.0, temp.values.get("temperature"), 0.001);
        assertTrue(temp.hasRealValues());
        assertTrue(temp.hasAnyData());

        // T21（golden）：type11 异常体温帧含可判读数据 → 结果候选（静默窗口收尾后控制器判失败）。
        byte[] temp36 = hex("690B0024000000000000000000000098");
        assertEquals("690B0024000000000000000000000098",
                ManualMeasureProtocol.hex(RingProtocol.command(0x69, 11, 0, 36)));
        assertTrue(ManualMeasureProtocol.isTerminalFrame(11, temp36));
        ManualMeasureProtocol.Reply t36 = ManualMeasureProtocol.parse(11, temp36);
        assertTrue(t36.ok());
        assertEquals(36, t36.rawTemperature);
        assertFalse(t36.temperatureAbnormal);
        assertEquals(23.6, t36.values.get("temperature"), 0.001);
        assertTrue(t36.hasRealValues());

        // 原版：celsius = raw/10，且 20 < celsius < 50。单字节 raw 最大 25.5，故 raw>=201 成功，raw<=200 异常。
        for (int raw = 1; raw <= 255; raw++) {
            ManualMeasureProtocol.Reply r = ManualMeasureProtocol.parse(11,
                    RingProtocol.command(0x69, 11, 0, raw));
            double celsius = (raw + 200) / 10.0;
            boolean ok = celsius > 20.0 && celsius < 50.0;
            assertEquals("raw=" + raw, !ok, r.temperatureAbnormal);
            assertEquals("raw=" + raw, ok, r.values.containsKey("temperature"));
            if (ok) assertEquals("raw=" + raw, celsius, r.values.get("temperature"), 0.001);
            assertEquals("raw=" + raw, ok, r.hasRealValues());
            assertTrue("raw=" + raw, ManualMeasureProtocol.isTerminalFrame(11,
                    RingProtocol.command(0x69, 11, 0, raw)));
        }

        // T21 口径：raw=0 是 0 值进度帧——不进入 values、非异常、非结果候选帧，等待真实值或超时。
        byte[] tempZero = hex("690B0000000000000000000000000074");
        assertEquals("690B0000000000000000000000000074",
                ManualMeasureProtocol.hex(RingProtocol.command(0x69, 11, 0, 0)));
        ManualMeasureProtocol.Reply t0 = ManualMeasureProtocol.parse(11, tempZero);
        assertTrue(t0.ok());
        assertEquals(0, t0.rawTemperature);
        assertFalse(t0.temperatureAbnormal);
        assertTrue(t0.values.isEmpty());
        assertFalse(t0.hasRealValues());
        assertFalse(t0.hasAnyData());
        assertFalse(ManualMeasureProtocol.isTerminalFrame(11, tempZero));
    }

    @Test public void temperaturePlausibleRangeMatchesOriginalApp() {
        assertEquals(20.0, ManualMeasureProtocol.TEMPERATURE_MIN_C, 0.0);
        assertEquals(50.0, ManualMeasureProtocol.TEMPERATURE_MAX_C, 0.0);
        assertFalse(ManualMeasureProtocol.plausibleTemperature(20.0));
        assertTrue(ManualMeasureProtocol.plausibleTemperature(20.1));
        assertTrue(ManualMeasureProtocol.plausibleTemperature(25.0));
        assertTrue(ManualMeasureProtocol.plausibleTemperature(36.5));
        assertTrue(ManualMeasureProtocol.plausibleTemperature(49.9));
        assertFalse(ManualMeasureProtocol.plausibleTemperature(50.0));
        assertFalse(ManualMeasureProtocol.plausibleTemperature(2.55));
        assertFalse(ManualMeasureProtocol.plausibleTemperature(0.0));
        assertFalse(ManualMeasureProtocol.plausibleTemperature(Double.NaN));
    }

    @Test public void oneClickParsesOnlyConfirmedFieldsAndIgnoresUnknownBytes() {
        byte[] frame = RingProtocol.command(0x69, 12, 0, 72, 45, 42, 11, 22, 250, 33, 44);
        ManualMeasureProtocol.Reply reply = ManualMeasureProtocol.parse(12, frame);
        assertTrue(reply.ok());
        assertEquals(4, reply.values.size());
        assertEquals(72.0, reply.values.get("heart_rate"), 0.001);
        assertEquals(45.0, reply.values.get("hrv"), 0.001);
        assertEquals(42.0, reply.values.get("pressure"), 0.001);
        // 原版 raw/10：250 → 25.0 °C，在 (20, 50) 内。
        assertEquals(250, reply.rawTemperature);
        assertFalse(reply.temperatureAbnormal);
        assertEquals(45.0, reply.values.get("temperature"), 0.001);
        assertTrue(reply.hasRealValues());
        // 未知字段（p[5..6]、p[8]、p[9]）不暴露、不猜测为其他指标。
        assertFalse(reply.values.containsKey("spo2"));
        assertFalse(reply.values.containsKey("sbp"));
        assertFalse(reply.values.containsKey("dbp"));
        assertFalse(reply.values.containsKey("rri"));
    }

    @Test public void oneClickTemperatureAbnormalNeverBlocksOtherConfirmedMetrics() {
        // p[7]=255 → 25.5 °C，原版 (20, 50) 内，体温项成功。
        byte[] frame = RingProtocol.command(0x69, 12, 0, 72, 45, 42, 11, 22, 255, 33, 44);
        ManualMeasureProtocol.Reply reply = ManualMeasureProtocol.parse(12, frame);
        assertTrue(reply.ok());
        assertFalse(reply.temperatureAbnormal);
        assertEquals(255, reply.rawTemperature);
        assertEquals(45.5, reply.values.get("temperature"), 0.001);
        assertTrue(reply.hasRealValues());
        assertTrue(ManualMeasureProtocol.isTerminalFrame(12, frame));
        assertEquals(72.0, reply.values.get("heart_rate"), 0.001);
        assertEquals(45.0, reply.values.get("hrv"), 0.001);
        assertEquals(42.0, reply.values.get("pressure"), 0.001);

        // 其它三项全 0、体温 raw=250 → 25.0 °C 有效，仅体温项成功。
        byte[] onlyTemp = RingProtocol.command(0x69, 12, 0, 0, 0, 0, 0, 0, 250, 0, 0);
        assertEquals("690C000000000000FA0000000000006F", ManualMeasureProtocol.hex(onlyTemp));
        ManualMeasureProtocol.Reply bad = ManualMeasureProtocol.parse(12, onlyTemp);
        assertTrue(bad.ok());
        assertFalse(bad.temperatureAbnormal);
        assertTrue(bad.hasRealValues());
        assertEquals(45.0, bad.values.get("temperature"), 0.001);
        assertTrue(ManualMeasureProtocol.isTerminalFrame(12, onlyTemp));

        // raw=36 → 3.6 °C，不在原版 (20, 50)：仅体温异常，且没有其它有效值。
        byte[] lowTemp = RingProtocol.command(0x69, 12, 0, 0, 0, 0, 0, 0, 36, 0, 0);
        ManualMeasureProtocol.Reply low = ManualMeasureProtocol.parse(12, lowTemp);
        assertFalse(low.temperatureAbnormal);
        assertTrue(low.hasRealValues());
        assertEquals(23.6, low.values.get("temperature"), 0.001);
    }

    @Test public void oneClickPartialValidValuesAreIndependent() {
        // 心率 72 有效，HRV/压力为 0，体温 raw=250 → 25.0 °C 有效。
        byte[] frame = RingProtocol.command(0x69, 12, 0, 72, 0, 0, 0, 0, 250, 0, 0);
        assertEquals("690C004800000000FA000000000000B7", ManualMeasureProtocol.hex(frame));
        assertTrue(RingProtocol.matches(frame, 0x69));
        ManualMeasureProtocol.Reply reply = ManualMeasureProtocol.parse(12, frame);
        assertTrue(reply.ok());
        assertTrue(reply.hasRealValues());
        assertFalse(reply.temperatureAbnormal);
        assertEquals(250, reply.rawTemperature);
        Map<String, Double> values = reply.values;
        assertEquals(2, values.size());
        assertEquals(72.0, values.get("heart_rate"), 0.001);
        assertEquals(45.0, values.get("temperature"), 0.001);
        assertFalse(values.containsKey("hrv"));
        assertFalse(values.containsKey("pressure"));

        // 心率 72 + 压力 42 有效，HRV 为 0，体温异常 → 两项有效照常恢复。
        byte[] two = RingProtocol.command(0x69, 12, 0, 72, 0, 42, 0, 0, 250, 0, 0);
        assertEquals("690C0048002A0000FA000000000000E1", ManualMeasureProtocol.hex(two));
        ManualMeasureProtocol.Reply pair = ManualMeasureProtocol.parse(12, two);
        assertEquals(3, pair.values.size());
        assertEquals(72.0, pair.values.get("heart_rate"), 0.001);
        assertEquals(42.0, pair.values.get("pressure"), 0.001);
        assertFalse(pair.values.containsKey("hrv"));
        assertEquals(45.0, pair.values.get("temperature"), 0.001);
        assertEquals("heart_rate,pressure,temperature", pair.validKeys());
    }

    @Test public void deviceFrameRaw161ConvertsTo36Point1ForType11AndType12() {
        // 真机终帧 rawTemperature=161：(161 + 200) / 10 = 36.1 °C，落在 (20, 50)。
        ManualMeasureProtocol.Reply single = ManualMeasureProtocol.parse(11,
                RingProtocol.command(0x69, 11, 0, 161));
        assertEquals(161, single.rawTemperature);
        assertFalse(single.temperatureAbnormal);
        assertEquals(36.1, single.values.get("temperature"), 0.001);

        byte[] oneClick = RingProtocol.command(0x69, 12, 0, 100, 39, 60, 0, 0, 161, 0, 0);
        ManualMeasureProtocol.Reply multi = ManualMeasureProtocol.parse(12, oneClick);
        assertEquals(161, multi.rawTemperature);
        assertFalse(multi.temperatureAbnormal);
        assertEquals(36.1, multi.values.get("temperature"), 0.001);
        assertEquals(100.0, multi.values.get("heart_rate"), 0.001);
        assertEquals(39.0, multi.values.get("hrv"), 0.001);
        assertEquals(60.0, multi.values.get("pressure"), 0.001);
    }
    @Test public void nonZeroStatusFailsWithStatusDetail() {
        ManualMeasureProtocol.Reply reply = ManualMeasureProtocol.parse(1,
                RingProtocol.command(0x69, 1, 3, 72));
        assertFalse(reply.ok());
        assertEquals(3, reply.status);
        assertTrue(reply.failure.contains("status=3"));
        assertTrue(reply.values.isEmpty());
    }

    @Test public void errorFrameTypeMismatchAndUnknownTypeFail() {
        ManualMeasureProtocol.Reply error = ManualMeasureProtocol.parse(1,
                RingProtocol.command(0xE9, 1, 0, 72));
        assertFalse(error.ok());
        assertEquals("戒指错误帧", error.failure);

        ManualMeasureProtocol.Reply mismatch = ManualMeasureProtocol.parse(1,
                RingProtocol.command(0x69, 3, 0, 98));
        assertFalse(mismatch.ok());

        ManualMeasureProtocol.Reply unknown = ManualMeasureProtocol.parse(99,
                RingProtocol.command(0x69, 99, 0, 1));
        assertFalse(unknown.ok());
    }

    @Test public void stopDebounceSuppressesSameTypeWithinWindowOnly() {
        long now = 10_000L;
        assertTrue(ManualMeasureProtocol.shouldSendStop(-1, -1, 12, now));
        assertFalse(ManualMeasureProtocol.shouldSendStop(12, now, 12, now + 999));
        assertTrue(ManualMeasureProtocol.shouldSendStop(12, now, 12, now + 1000));
        assertTrue(ManualMeasureProtocol.shouldSendStop(12, now, 1, now + 10));
    }

    @Test public void settleWindowIsPositiveAndShorterThanTimeout() {
        assertTrue(ManualMeasureProtocol.SETTLE_MS > 0);
        assertTrue(ManualMeasureProtocol.SETTLE_MS * 5 < ManualMeasureProtocol.DEFAULT_TIMEOUT_MS);
    }
}