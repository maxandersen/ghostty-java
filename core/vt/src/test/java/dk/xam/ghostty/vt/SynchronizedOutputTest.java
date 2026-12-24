package dk.xam.ghostty.vt;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.jupiter.api.Assertions.*;

class SynchronizedOutputTest {
    private static final String BEGIN = "\033[?2026h";
    private static final String END = "\033[?2026l";

    @Test void splitWritesKeepPreviousFrameButAnswerQueriesImmediately() {
        try (var t = GhosttyTerminal.create(12, 3); var frames = t.createRenderState()) {
            var replies = new ByteArrayOutputStream();
            t.effects().onWritePty(replies::writeBytes);
            t.write("before\033[?20");
            assertTrue(frames.updateIfReady());
            var row = frames.row(0);
            t.write("26h\rhidden\033[6n");
            assertFalse(frames.updateIfReady());
            assertEquals("before", row.text());
            assertEquals("\033[1;7R", replies.toString(US_ASCII));
            t.write("\rafter!\033[?202");
            assertFalse(frames.updateIfReady());
            t.write("6l");
            assertTrue(frames.updateIfReady());
            assertEquals("after!", frames.row(0).text());
            assertThrows(StaleViewException.class, row::text);
        }
    }

    @Test void burstsCoalesceAndOnlyTheLastHoldMatters() {
        try (var t = GhosttyTerminal.create(12, 3); var frames = t.createRenderState()) {
            t.write((BEGIN + "x\r" + END).repeat(1000) + BEGIN + "last");
            assertFalse(frames.updateIfReady());
            t.write(BEGIN + "!" + END);
            assertTrue(frames.updateIfReady());
            assertEquals("last!", frames.row(0).text());
        }
    }

    @Test void resizeAndBothKindsOfResetReleaseTheHold() {
        try (var t = GhosttyTerminal.create(12, 3); var frames = t.createRenderState()) {
            t.write(BEGIN + "resize");
            t.resize(20, 4);
            assertTrue(frames.updateIfReady());
            assertEquals(20, frames.columns());
            t.write(BEGIN + "reset");
            t.reset();
            assertTrue(frames.updateIfReady());
            t.write(BEGIN + "reset\033c");
            assertTrue(frames.updateIfReady());
            assertEquals("", frames.row(0).text());
        }
    }
}
