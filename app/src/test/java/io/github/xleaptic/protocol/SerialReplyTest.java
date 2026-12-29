package io.github.xleaptic.protocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

/** v0.6.1: serial reply state machine (sleep 39 no longer waits for a nap frame 62 that never comes). */
public class SerialReplyTest {
    private static final ZonedDateTime ANCHOR = ZonedDateTime.parse("2026-12-03T12:34:56+08:00[Asia/Shanghai]");

    /** 23:58→00:00 in two 1-minute stages, daysAgo = 1 (wake date = anchor day). */
    private static byte[] sleepFrame(int action) {
        return RingProtocol.envelope(action, new byte[]{1, 1, 8, (byte) 0x9e, 5, (byte) 0xa0, 5, 2, 1, 3, 1});
    }

    @Test public void mainSleepFrameAloneClosesQuietlyWithoutNapFrame() {
        SyncReport.Row row = new SyncReport(0).add("读取睡眠及小睡", "serial");
        List<Sample> out = new ArrayList<>();
        SerialReply reply = new SerialReply(39, ANCHOR, s -> true, out::add, row);
        assertFalse("without a nap frame the reply must not wait for the 20 s timeout",
                reply.feed(sleepFrame(39)));
        assertTrue(reply.mainSeen());
        assertFalse(reply.napSeen());
        assertTrue("a quiet window may close the request once the main frame arrived", reply.settleReady());
        assertEquals(2, out.size());
        assertEquals(1, row.frames);
        assertEquals(2, row.decoded);
        assertEquals(2, row.kept);
        assertTrue(row.noteText().contains("载荷"));
    }

    @Test public void napFrameThenMainSleepFinishesImmediately() {
        SyncReport.Row row = new SyncReport(0).add("读取睡眠及小睡", "serial");
        List<Sample> out = new ArrayList<>();
        SerialReply reply = new SerialReply(39, ANCHOR, s -> true, out::add, row);
        assertFalse(reply.feed(sleepFrame(62)));
        assertTrue(reply.napSeen());
        assertTrue(reply.settleReady());
        assertTrue("both frames seen → immediate finish", reply.feed(sleepFrame(39)));
        assertEquals(4, row.decoded);
        assertTrue(row.noteText().contains("62,39") || row.line().contains("62,39"));
    }

    @Test public void noDataSleepFrameStillMarksReplyReady() {
        SyncReport.Row row = new SyncReport(0).add("读取睡眠及小睡", "serial");
        List<Sample> out = new ArrayList<>();
        SerialReply reply = new SerialReply(39, ANCHOR, s -> true, out::add, row);
        byte[] empty = RingProtocol.envelope(39, new byte[]{0});
        assertFalse(reply.feed(empty));
        assertTrue(reply.settleReady());
        assertTrue(out.isEmpty());
        assertEquals(1, row.frames);
        assertEquals(0, row.decoded);
        row.ok();
        assertEquals("成功·无样本", row.status);
    }

    @Test public void plannedDayFilterCountsKeptSamplesSeparately() {
        SyncReport.Row row = new SyncReport(0).add("读取睡眠及小睡", "serial");
        List<Sample> out = new ArrayList<>();
        SerialReply reply = new SerialReply(39, ANCHOR, s -> false, out::add, row);
        reply.feed(sleepFrame(39));
        assertTrue(out.isEmpty());
        assertEquals(2, row.decoded);
        assertEquals(0, row.kept);
        assertEquals(2, reply.droppedByPlan);
        assertTrue(row.noteText().contains("计划外日期丢弃 2 样本"));
        row.ok();
        assertEquals("成功", row.status);
        assertEquals(0, row.kept);
    }

    @Test public void malformedSleepRecordDoesNotThrowOrLoseTheFrame() {
        SyncReport.Row row = new SyncReport(0).add("读取睡眠及小睡", "serial");
        List<Sample> out = new ArrayList<>();
        SerialReply reply = new SerialReply(39, ANCHOR, s -> true, out::add, row);
        // day record declares length 8 but the frame ends after the header → decoder yields nothing, no throw
        byte[] truncated = RingProtocol.envelope(39, new byte[]{1, 1, 8, 0x00, 0x00});
        assertFalse(reply.feed(truncated));
        assertTrue(reply.settleReady());
        assertTrue(out.isEmpty());
        assertEquals(1, row.frames);
        assertEquals(0, row.decoded);
    }

    @Test public void unrelatedFramesAreCountedButIgnoredForSamples() {
        SyncReport.Row row = new SyncReport(0).add("读取体温", "serial");
        List<Sample> out = new ArrayList<>();
        SerialReply reply = new SerialReply(37, ANCHOR, s -> true, out::add, row);
        byte[] temperature = RingProtocol.envelope(37, new byte[]{1, 30, (byte) 185});
        byte[] otherAction = RingProtocol.envelope(42, new byte[]{0});
        byte[] chunk = new byte[temperature.length + otherAction.length];
        System.arraycopy(temperature, 0, chunk, 0, temperature.length);
        System.arraycopy(otherAction, 0, chunk, temperature.length, otherAction.length);
        // Actions 37/42 no longer complete on the first frame; the quiet window owns closing.
        assertFalse(reply.feed(chunk));
        assertTrue(reply.settleReady());
        assertEquals(2, row.frames);
        assertEquals(1, out.size());
        assertEquals(Sample.TEMPERATURE, out.get(0).metric);
        assertNotNull(reply);
        assertEquals(1, row.decoded);
        assertEquals(1, row.kept);
    }

    @Test public void temperatureAndSpo2KeepAllDayFramesUntilQuietWindow() {
        // Two temperature day frames (daysAgo=0 and 1) fed to one request: first frame must not
        // finish; both day samples survive and settleReady becomes true for the 900 ms window.
        SyncReport.Row tempRow = new SyncReport(0).add("读取体温", "serial");
        List<Sample> temps = new ArrayList<>();
        SerialReply temp = new SerialReply(37, ANCHOR, s -> true, temps::add, tempRow);
        assertFalse(temp.feed(RingProtocol.envelope(37, new byte[]{0, 30, (byte) 185})));
        assertFalse("first 37 frame must not close a multi-day request",
                temp.feed(RingProtocol.envelope(37, new byte[]{1, 30, (byte) 190})));
        assertTrue(temp.settleReady());
        assertEquals(2, temps.size());
        assertEquals(2, tempRow.frames);
        assertEquals(2, tempRow.decoded);
        assertEquals(2, tempRow.kept);
        assertFalse(temps.get(0).startMillis == temps.get(1).startMillis);

        // Two SpO2 day frames (daysAgo=0 and 1) also stay open and both decode.
        SyncReport.Row spo2Row = new SyncReport(0).add("读取血氧", "serial");
        List<Sample> spo2 = new ArrayList<>();
        SerialReply oxygen = new SerialReply(42, ANCHOR, s -> true, spo2::add, spo2Row);
        byte[] day0 = new byte[49];
        day0[0] = 0; day0[3] = 97;
        byte[] day1 = new byte[49];
        day1[0] = 1; day1[3] = 98;
        assertFalse(oxygen.feed(RingProtocol.envelope(42, day0)));
        assertFalse("first 42 frame must not close a multi-day request",
                oxygen.feed(RingProtocol.envelope(42, day1)));
        assertTrue(oxygen.settleReady());
        assertEquals(2, spo2.size());
        assertEquals(2, spo2Row.frames);
        assertEquals(2, spo2Row.decoded);
    }
}