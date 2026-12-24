package dk.xam.ghostty.tamboui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Position;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyEventKind;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import dk.xam.ghostty.vt.GhosttyTerminal;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class TerminalEventsTest {
    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();

    @Test void routesTextAndKeysAccordingToTheChildModes() {
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t)) {
            view.handle(KeyEvent.ofChar('A', KeyModifiers.SHIFT), sent::writeBytes);
            view.handle(KeyEvent.ofChar(0x1f680), sent::writeBytes);
            view.handle(KeyEvent.ofChar('c', KeyModifiers.CTRL), sent::writeBytes);
            view.handle(KeyEvent.ofKey(KeyCode.ENTER), sent::writeBytes);
            view.handle(KeyEvent.ofKey(KeyCode.UP), sent::writeBytes);
            t.write("\033[?1h");
            view.handle(KeyEvent.ofKey(KeyCode.UP), sent::writeBytes);
            view.handle(KeyEvent.ofKey(KeyCode.UP, KeyModifiers.NONE, KeyEventKind.RELEASE), sent::writeBytes);
            t.write("\033[>1u");
            view.handle(KeyEvent.ofChar('c', KeyModifiers.CTRL), sent::writeBytes);
            assertEquals("A🚀\003\r\033[A\033OA\033[99;5u", sent.toString(UTF_8));
        }
    }

    @Test void refusesMultilinePastesUnlessApprovedAndUsesBracketedPaste() {
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t)) {
            var paste = new PasteEvent("one\ntwo");
            assertTrue(view.handle(paste, sent::writeBytes));
            assertEquals(0, sent.size());
            t.write("\033[?2004h");
            view.handle(paste, sent::writeBytes, text -> true);
            assertEquals("\033[200~one\ntwo\033[201~", sent.toString(UTF_8));
        }
    }

    @Test void offsetsCursorAndMouseInsidePanelAndLeavesBordersToTheHost() {
        try (var t = GhosttyTerminal.create(10, 4); var view = new TerminalWidget(t)) {
            t.write("\033[?1000h\033[?1006hHi");
            var frame = Frame.forTesting(Buffer.empty(Rect.of(18, 12)));
            frame.renderWidget(view, new Rect(3, 2, 10, 4));
            view.placeCursor(frame);
            assertEquals(new Position(5, 2), frame.cursorPosition().orElseThrow());
            assertFalse(view.handle(MouseEvent.press(MouseButton.LEFT, 2, 2), sent::writeBytes));
            view.handle(MouseEvent.press(MouseButton.LEFT, 4, 3), sent::writeBytes);
            view.handle(MouseEvent.release(MouseButton.LEFT, 4, 3), sent::writeBytes);
            assertEquals("\033[<0;2;2M\033[<0;2;2m", sent.toString(UTF_8));

            t.resize(10, 4, 8, 16);
            t.write("\033[?1016h");
            frame.renderWidget(view, new Rect(3, 2, 10, 4));
            sent.reset();
            view.handle(MouseEvent.press(MouseButton.LEFT, 4, 3), sent::writeBytes);
            assertEquals("\033[<0;8;16M", sent.toString(UTF_8));
        }
    }

    @Test void wheelScrollsLocallyWithoutTrackingAndTypingReturnsToBottom() {
        try (var t = GhosttyTerminal.create(10, 3); var view = new TerminalWidget(t)) {
            t.write("line\r\n".repeat(10));
            var buffer = Buffer.empty(Rect.of(10, 3));
            view.render(buffer.area(), buffer);
            assertTrue(view.handle(MouseEvent.scrollUp(1, 1), sent::writeBytes));
            assertFalse(t.scrollback().viewportAtBottom());
            view.handle(KeyEvent.ofChar('q'), sent::writeBytes);
            assertTrue(t.scrollback().viewportAtBottom());
            assertEquals("q", sent.toString(UTF_8));
        }
    }
}
