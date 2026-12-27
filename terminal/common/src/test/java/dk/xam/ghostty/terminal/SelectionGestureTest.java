package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.Selection;
import org.junit.jupiter.api.Test;

import static dk.xam.ghostty.terminal.SelectionGesture.adjustAndReveal;
import static org.junit.jupiter.api.Assertions.*;

class SelectionGestureTest {
    @Test void marginKeepsIndentationAndIgnoresHorizontalMotionEvenWhenScrolling() {
        try (var t = GhosttyTerminal.create(20, 3)) {
            t.write("| fn {\r\n|   body\r\n| }\r\n| end");
            var gesture = new SelectionGesture(t);
            gesture.press(2, 1, 1, SelectionGesture.Shape.MARGIN);
            assertTrue(gesture.drag(0, -1));
            assertTrue(gesture.scroll());
            gesture.release();
            assertEquals("fn {\n  body\n}", t.selection().text());
            gesture.press(2, 0, 1, SelectionGesture.Shape.RECTANGLE);
            gesture.drag(4, 1);
            gesture.release();
            assertEquals("fn\n  b", t.selection().text());
            gesture.press(2, 1, 1, SelectionGesture.Shape.MARGIN);
            gesture.release();
            assertEquals("", t.selection().text());
        }
    }

    @Test void keyboardCanFollowTheMovingEnd() {
        try (var t = GhosttyTerminal.create(10, 3)) {
            t.write("zero\r\none\r\ntwo\r\nthree\r\nfour");
            var s = t.selection();
            var history = t.scrollback();
            assertFalse(adjustAndReveal(t, Selection.Adjust.UP));
            s.start(0, 0, Selection.Unit.CELL);
            assertTrue(adjustAndReveal(t, Selection.Adjust.UP));
            assertEquals(1, history.scrollbar().offset());
            assertEquals("one\nt", s.text());
            assertTrue(adjustAndReveal(t, Selection.Adjust.DOWN));
            assertEquals(1, history.scrollbar().offset());
            assertTrue(adjustAndReveal(t, Selection.Adjust.DOWN));
            assertTrue(adjustAndReveal(t, Selection.Adjust.DOWN));
            assertTrue(history.viewportAtBottom());
            history.scrollToTop();
            assertTrue(s.adjust(Selection.Adjust.LEFT));
            assertEquals(0, history.scrollbar().offset());
        }
    }
}
