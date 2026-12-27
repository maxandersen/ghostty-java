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
import dev.tamboui.tui.event.MouseEventKind;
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

    @Test void marginDragSkipsGuttersAndPreservesIndentation() {
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t)) {
            t.write("> abc\r\n>   def");
            var buffer = Buffer.empty(Rect.of(12, 3));
            view.selectionShape(dk.xam.ghostty.terminal.SelectionGesture.Shape.MARGIN)
                    .selectionColors(-1, 0x123456).render(buffer.area(), buffer);
            view.handle(MouseEvent.press(MouseButton.LEFT, 2, 0), sent::writeBytes);
            view.handle(MouseEvent.drag(MouseButton.LEFT, 3, 1), sent::writeBytes);
            view.handle(MouseEvent.release(MouseButton.LEFT, 3, 1), sent::writeBytes);
            assertEquals("abc\n  def", t.selection().text());
            view.render(buffer.area(), buffer);
            assertNotEquals(buffer.get(0, 1).style(), buffer.get(4, 1).style());
        }
    }

    @Test void localDragAndRepeatedClicksSelectInsideAnOffsetPane() {
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t)) {
            t.write("hello world");
            view.render(new Rect(3, 2, 12, 3), Buffer.empty(Rect.of(20, 6)));
            assertTrue(view.handle(MouseEvent.press(MouseButton.LEFT, 3, 2), sent::writeBytes));
            assertTrue(view.handle(MouseEvent.drag(MouseButton.LEFT, 7, 2), sent::writeBytes));
            assertTrue(view.handle(MouseEvent.release(MouseButton.LEFT, 20, 2), sent::writeBytes));
            assertEquals("hello", t.selection().text());

            for (String expected : java.util.List.of("", "world", "hello world")) {
                view.handle(MouseEvent.press(MouseButton.LEFT, 10, 2), sent::writeBytes);
                view.handle(MouseEvent.release(MouseButton.LEFT, 10, 2), sent::writeBytes);
                assertEquals(expected, t.selection().text());
            }
            assertEquals(0, sent.size());
        }
    }

    @Test void draggingAbovePaneScrollsUntilFocusLoss() throws InterruptedException {
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t)) {
            t.write("one\r\ntwo\r\nthree\r\nfour\r\nfive");
            view.render(new Rect(0, 1, 12, 3), Buffer.empty(Rect.of(12, 4)));
            view.handle(MouseEvent.press(MouseButton.LEFT, 2, 2), sent::writeBytes);
            view.handle(MouseEvent.drag(MouseButton.LEFT, 0, 0), sent::writeBytes);
            Thread.sleep(80);
            assertTrue(view.scrollSelection());
            assertTrue(t.selection().text().startsWith("two"));
            view.resetMouse();
            Thread.sleep(80);
            assertFalse(view.scrollSelection());
            assertTrue(t.selection().text().startsWith("two"));
        }
    }

    @Test void shiftPressKeepsDragLocalEvenIfShiftIsReleased() {
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t)) {
            t.write("hello world\033[?1002h\033[?1006h");
            view.render(Rect.of(12, 3), Buffer.empty(Rect.of(12, 3)));
            view.handle(new MouseEvent(MouseEventKind.PRESS, MouseButton.LEFT, 0, 0, KeyModifiers.SHIFT), sent::writeBytes);
            view.handle(MouseEvent.drag(MouseButton.LEFT, 4, 0), sent::writeBytes);
            view.handle(MouseEvent.release(MouseButton.LEFT, 4, 0), sent::writeBytes);
            assertEquals("hello", t.selection().text());
            assertEquals(0, sent.size());
            view.handle(MouseEvent.press(MouseButton.LEFT, 1, 0), sent::writeBytes);
            view.handle(MouseEvent.release(MouseButton.LEFT, 1, 0), sent::writeBytes);
            assertEquals("\033[<0;2;1M\033[<0;2;1m", sent.toString(UTF_8));
        }
    }

    @Test void linksFollowSoftWrapsButStopAtAnotherTarget() {
        var links = new java.util.ArrayList<TerminalLink>();
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t).onLink(links::add)) {
            var buffer = Buffer.empty(Rect.of(12, 3));
            t.write("\033]8;;https://example.org\033\\https://example.org"
                    + "\033]8;;https://other.org\033\\more\033]8;;\033\\");
            view.render(buffer.area(), buffer);
            view.handle(MouseEvent.press(MouseButton.LEFT, 2, 1), sent::writeBytes);
            view.handle(MouseEvent.press(MouseButton.LEFT, 8, 1), sent::writeBytes);
            assertEquals("https://example.org", links.getFirst().label());
            assertEquals("https://example.org", links.getFirst().target());
            assertEquals("more", links.getLast().label());
            assertEquals("https://other.org", links.getLast().target());
            view.render(Rect.of(12, 1), buffer);
            view.handle(MouseEvent.press(MouseButton.LEFT, 0, 0), sent::writeBytes);
            assertTrue(links.getLast().truncated());
            assertEquals("https://exam", links.getLast().label());
        }
    }

    @Test void linksUseTheDisplayedTargetAndRespectMouseTracking() {
        var links = new java.util.ArrayList<TerminalLink>();
        try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalWidget(t).onLink(links::add)) {
            var buffer = Buffer.empty(Rect.of(20, 6));
            var area = new Rect(3, 2, 14, 4);
            var click = MouseEvent.press(MouseButton.LEFT, 4, 2);
            t.write("\033]8;;app:42\033\\界go\033]8;;\033\\plain");
            view.render(area, buffer);
            assertTrue(view.handle(click, sent::writeBytes));
            assertFalse(view.handle(MouseEvent.release(MouseButton.LEFT, 4, 2), sent::writeBytes));
            assertFalse(view.handle(MouseEvent.press(MouseButton.RIGHT, 5, 2), sent::writeBytes));
            assertTrue(view.handle(MouseEvent.press(MouseButton.LEFT, 7, 2), sent::writeBytes));
            view.handle(MouseEvent.release(MouseButton.LEFT, 7, 2), sent::writeBytes);
            assertFalse(view.handle(MouseEvent.press(MouseButton.LEFT, 16, 2), sent::writeBytes));
            t.write("\r\033]8;;app:99\033\\界go\033]8;;\033\\");
            assertTrue(view.handle(click, sent::writeBytes), "stale link falls back to local selection");
            assertEquals(1, links.size());
            assertEquals(new TerminalLink("界go", "app:42", 1, 0, KeyModifiers.NONE, false), links.getFirst());

            t.write("\033[?1000h\033[?1006h");
            view.render(area, buffer);
            view.handle(click, sent::writeBytes);
            assertEquals("\033[<0;2;1M", sent.toString(UTF_8));
            var shifted = new MouseEvent(MouseEventKind.PRESS, MouseButton.LEFT, 5, 2, KeyModifiers.SHIFT);
            assertTrue(view.handle(shifted, sent::writeBytes));
            assertEquals(2, links.size());
            assertEquals(new TerminalLink("界go", "app:99", 2, 0, KeyModifiers.SHIFT, false), links.getLast());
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
