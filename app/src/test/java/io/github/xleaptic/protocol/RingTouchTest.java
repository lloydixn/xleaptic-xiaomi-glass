package io.github.xleaptic.protocol;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class RingTouchTest {
    @Test public void onlyValidCustomButtonNotificationsReachTheMapper() {
        byte[] tap = RingProtocol.command(0x73, 0x2d, 3);
        assertEquals(3, RingTouch.buttonEvent(tap));
        assertEquals(2, RingTouch.buttonEvent(RingProtocol.command(0x78, 0x2d, 2)));
        tap[15]++;
        assertEquals(0, RingTouch.buttonEvent(tap));
        assertEquals(0, RingTouch.buttonEvent(RingProtocol.command(0x73, 0x2c, 3)));
        assertEquals(0, RingTouch.buttonEvent(RingProtocol.command(0xf3, 0x2d, 3)));
    }

    @Test public void ignoresWriteAckWhenReadingAppMode() {
        assertArrayEquals(RingProtocol.command(59, 1, 0), RingTouch.readMode());
        assertArrayEquals(RingProtocol.command(59, 2, 0, 9), RingTouch.writeMode(RingTouch.EVENT_MODE));
        assertNull(RingTouch.modeFromReply(RingProtocol.command(59, 2, 0, 9)));
        assertNull(RingTouch.modeFromReply(RingProtocol.command(59, 1, 1, 5)));
        assertEquals(Integer.valueOf(5), RingTouch.modeFromReply(RingProtocol.command(59, 1, 0, 5)));
    }

    @Test public void singleDoubleAndTripleAreMutuallyExclusive() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        for (int i=0; i<3; i++) touch.accept(3, i*150L, events::add);
        assertFalse(touch.hasPendingTaps());
        touch.flush(events::add);
        touch.accept(3, 1000, events::add);
        touch.accept(3, 1700, events::add); // delayed event loop: previous single has expired
        touch.accept(3, 1900, events::add);
        touch.flush(events::add);
        assertEquals(Arrays.asList(Gesture.TRIPLE_TAP, Gesture.SINGLE_TAP, Gesture.DOUBLE_TAP), events);
    }

    @Test public void movementSeparatesTapSequencesAndDisconnectDiscardsPendingTap() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        touch.accept(3, 0, events::add);
        touch.accept(2, 100, events::add);
        touch.accept(1, 200, events::add);
        touch.accept(4, 300, events::add);
        touch.accept(3, 400, events::add);
        touch.reset();
        touch.flush(events::add);
        assertEquals(Arrays.asList(Gesture.SINGLE_TAP, Gesture.SWIPE_UP, Gesture.SWIPE_DOWN, Gesture.LONG_PRESS), events);
    }

    @Test public void tripleTapStillTriggersImmediatelyWithinReducedWindow() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        touch.accept(3, 0, events::add);
        touch.accept(3, 390, events::add);
        touch.accept(3, 780, events::add);
        assertEquals(Collections.singletonList(Gesture.TRIPLE_TAP), events);
        assertFalse(touch.hasPendingTaps());
    }

    @Test public void remainingWindowCountsDownFromArrivalDeadline() {
        assertEquals(400L, RingTouch.remainingWindow(0L, 0L));
        assertEquals(250L, RingTouch.remainingWindow(0L, 150L));
        assertEquals(0L, RingTouch.remainingWindow(0L, 400L));
        assertEquals(0L, RingTouch.remainingWindow(0L, 401L));
        assertEquals(0L, RingTouch.remainingWindow(0L, 999L));
    }

    @Test public void gapOfExactlyWindowStaysInSameGroup() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        touch.accept(3, 0, events::add);
        touch.accept(3, 400, events::add);
        assertTrue(events.isEmpty());
        touch.flush(events::add);
        assertEquals(Collections.singletonList(Gesture.DOUBLE_TAP), events);
    }

    @Test public void gapOverWindowFlushesPreviousAsSingleBeforeNextGroup() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        touch.accept(3, 0, events::add);
        touch.accept(3, 401, events::add);
        assertEquals(Collections.singletonList(Gesture.SINGLE_TAP), events);
        touch.flush(events::add);
        assertEquals(Arrays.asList(Gesture.SINGLE_TAP, Gesture.SINGLE_TAP), events);
    }

    @Test public void arrivalStampsDecideGroupingIndependentOfProcessingDelay() {
        // 第 2 击到帧只比第 1 击晚 150ms（即使主线程在之后才处理），仍应归为同一组双击。
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        touch.accept(3, 1000, events::add);
        touch.accept(3, 1150, events::add);
        touch.flush(events::add);
        assertEquals(Collections.singletonList(Gesture.DOUBLE_TAP), events);
    }

    @Test public void fourthTapAfterTripleStartsNewSequence() {
        RingTouch touch = new RingTouch();
        List<Gesture> events = new ArrayList<>();
        touch.accept(3, 0, events::add);
        touch.accept(3, 150, events::add);
        touch.accept(3, 300, events::add);
        assertEquals(Collections.singletonList(Gesture.TRIPLE_TAP), events);
        touch.accept(3, 450, events::add);
        touch.flush(events::add);
        assertEquals(Arrays.asList(Gesture.TRIPLE_TAP, Gesture.SINGLE_TAP), events);
    }
}
