package io.github.xleaptic;

import org.junit.Test;

import io.github.xleaptic.protocol.ReminderProtocol;

import static org.junit.Assert.assertEquals;

/** Pure-Java display-text composition (notification Bundle parse needs device/Robolectric). */
public class MessageReminderParseTest {
    @Test public void messageDisplayTextJoinsTitleAndBody() {
        assertEquals("Alice Hello", ReminderProtocol.messageDisplayText("Alice", "Hello"));
        assertEquals("Hello", ReminderProtocol.messageDisplayText("", "Hello"));
        assertEquals("Alice", ReminderProtocol.messageDisplayText("Alice", null));
        assertEquals("Alice says hi", ReminderProtocol.messageDisplayText("Alice", "Alice says hi"));
    }
}
