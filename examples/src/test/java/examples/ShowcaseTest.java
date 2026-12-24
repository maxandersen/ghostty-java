package examples;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dk.xam.ghostty.pty.PtySession;
import dk.xam.ghostty.tamboui.TerminalWidget;
import dk.xam.ghostty.vt.GhosttyTerminal;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class ShowcaseTest {
    @Test void playgroundNavigatesByKeyboardAndMouseAndHandlesSmallWindows() {
        var demo = new Playground();
        var buffer = Buffer.empty(Rect.of(78, 21));
        var frame = Frame.forTesting(buffer);
        demo.draw(frame);
        assertTrue(buffer.toAnsiString().codePoints().anyMatch(c -> c >= 0x2800 && c <= 0x28ff));
        assertTrue(buffer.get(63, 18).style().hyperlink().isPresent());
        buffer = Buffer.empty(Rect.of(150, 46));
        frame = Frame.forTesting(buffer);
        demo.update(KeyEvent.ofChar('2'));
        demo.draw(frame);
        assertEquals("━", buffer.get(149, 1).symbol());
        assertEquals("▀", buffer.get(0, 3).symbol());
        assertEquals("▀", buffer.get(149, 42).symbol());
        assertEquals("q", buffer.get(143, 45).symbol());
        demo.update(MouseEvent.scrollDown(1, 1));
        demo.draw(frame);
        assertTrue(buffer.toAnsiString().contains("Kitty RGB"));
        var small = Buffer.empty(Rect.of(22, 6));
        demo.draw(Frame.forTesting(small));
        assertTrue(small.toAnsiString().contains("Resize"));
    }

    @Test void playgroundImageIsARealTerminalPlacement() {
        try (var t = GhosttyTerminal.create(80, 24); var state = t.createRenderState()) {
            t.resize(80, 24, 8, 16);
            t.graphics().setStorageLimit(1 << 20);
            t.write(Playground.kitty(new Rect(1, 3, 76, 14)));
            state.update();
            var ids = new ArrayList<Integer>();
            state.forEachImage(image -> ids.add(image.imageId()));
            assertEquals(1, ids.size());
            assertTrue(ids.getFirst() > 0);
            assertEquals(0, t.cursorX());
            assertEquals(0, t.cursorY());
        }
    }

    @Test void inspectorShowsShellReportsAndSamplesStyledLinksWithoutOpeningThem() throws Exception {
        try (var session = new PtySession(70, 17); var view = new TerminalWidget(session.terminal())) {
            var inspector = new Inspector(session);
            var t = session.terminal();
            t.write("\033]133;D;42\007\033]9;4;1;75\007\033[1;38;2;18;52;86m\033]8;;demo:test\007Hi\033]8;;\007");
            var buffer = Buffer.empty(Rect.of(105, 26));
            inspector.draw(Frame.forTesting(buffer), session, view);
            assertTrue(buffer.toAnsiString().contains("COMMAND_END  exit 42"));
            assertTrue(buffer.toAnsiString().contains("75%"));
            var sample = Inspector.inspect(t, 1, 0);
            assertTrue(sample.get(0).contains("U+0069"));
            assertTrue(sample.get(1).contains("#123456"));
            assertTrue(sample.get(1).contains("bold"));
            assertTrue(sample.get(2).contains("Hi  →  demo:test"));
            inspector.draw(Frame.forTesting(Buffer.empty(Rect.of(50, 16))), session, view);
            assertEquals(50, t.columns());
            assertEquals(11, t.rows());
        }
    }
}
