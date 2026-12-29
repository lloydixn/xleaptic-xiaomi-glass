package io.github.xleaptic.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** v0.6.1: sync diagnostics rows (收帧 / 解码 / 入库 / 状态 / 失败原因) stay observable and formatted. */
public class SyncReportTest {
    @Test public void rowsKeepCountersStatusAndNotesInRequestOrder() {
        SyncReport report = new SyncReport(1_000L);
        SyncReport.Row sleep = report.add("读取睡眠及小睡", "serial");
        sleep.frames = 1;
        sleep.decoded = 0;
        sleep.kept = 0;
        sleep.sawCode(39);
        sleep.note("载荷 bc 27 01 00");
        sleep.ok();
        SyncReport.Row pressure = report.add("今天 · 压力", "history");
        pressure.frames = 4;
        pressure.decoded = 10;
        pressure.kept = 10;
        pressure.note("间隔 30 分 · 已收 5 包");
        pressure.ok();
        SyncReport.Row hr = report.add("今天 · 心率", "history");
        hr.fail("响应超时");
        report.finish(false, "未完成：今天 · 心率（响应超时）");

        assertEquals(3, report.rows().size());
        assertFalse(report.complete());
        String text = report.format();
        assertTrue(text.startsWith("上次同步："));
        assertTrue(text.contains("未完成 · 未完成：今天 · 心率（响应超时）"));
        assertTrue(text.contains("读取睡眠及小睡 [serial] ｜ 收帧 1 · 解码 0 · 入库 0 ｜ 成功·无样本 ｜ 帧类型 39 ｜ 载荷 bc 27 01 00"));
        assertTrue(text.contains("今天 · 压力 [history] ｜ 收帧 4 · 解码 10 · 入库 10 ｜ 成功 ｜ 间隔 30 分 · 已收 5 包"));
        assertTrue(text.contains("今天 · 心率 [history] ｜ 收帧 0 · 解码 0 · 入库 0 ｜ 失败：响应超时"));
        // order follows the sync queue
        assertTrue(text.indexOf("读取睡眠及小睡") < text.indexOf("今天 · 压力 [history]"));
        assertTrue(text.indexOf("今天 · 压力 [history]") < text.indexOf("今天 · 心率 [history]"));
    }

    @Test public void okStatusDistinguishesCommandAndDataRows() {
        SyncReport report = new SyncReport(0);
        SyncReport.Row clock = report.add("校准时间", "command");
        clock.frames = 1;
        clock.ok();
        assertEquals("成功", clock.status);

        SyncReport.Row empty = report.add("读取体温", "serial");
        empty.ok();
        assertEquals("无应答帧", empty.status);

        empty.frames = 1;
        empty.ok();
        assertEquals("成功·无样本", empty.status);

        empty.decoded = 3;
        empty.ok();
        assertEquals("成功", empty.status);
    }

    @Test public void optionalCommandRowWithZeroFramesIsStillSuccess() {
        SyncReport report = new SyncReport(0);
        SyncReport.Row clock = report.add("校准时间", "command");
        clock.ackOptional = true;
        clock.frames = 0;
        clock.ok();
        assertEquals("成功·命令无需计数", clock.status);

        SyncReport.Row battery = report.add("读取电量", "command");
        battery.ackOptional = true;
        battery.frames = 1;
        battery.decoded = 0;
        battery.kept = 0;
        battery.ok();
        assertEquals("成功", battery.status);
    }

    @Test public void hexPreviewIsBoundedAndPadsSingleBytes() {
        byte[] payload = {(byte) 0xbc, 0x00, 0x0f, (byte) 0xff, 0x10};
        assertEquals("bc 00 0f ff", SyncReport.hex(payload, 0, 4));
        assertEquals("0f ff 10", SyncReport.hex(payload, 2, 16));
        assertEquals("", SyncReport.hex(payload, 5, 4));
        assertEquals("", SyncReport.hex(null, 0, 4));
    }
}