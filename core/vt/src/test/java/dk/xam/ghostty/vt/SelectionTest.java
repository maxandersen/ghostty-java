package dk.xam.ghostty.vt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SelectionTest {
    @Test void rectangleKeepsBothColumnEdgesInEitherDirection() {
        try (var t = GhosttyTerminal.create(18, 4)) {
            t.write("| abcdef\r\n|   hi\r\n| xyz");
            var s = t.selection();
            s.start(2, 0, Selection.Unit.RECTANGLE);
            s.extendTo(4, 2);
            assertEquals("abc\n  h\nxyz", s.text());
            s.start(4, 2, Selection.Unit.RECTANGLE);
            s.extendTo(2, 0);
            assertEquals("abc\n  h\nxyz", s.text());
            s.start(2, 2, Selection.Unit.RECTANGLE);
            s.extendTo(17, 0);
            assertEquals("abcdef\n  hi\nxyz", s.text());
        }
    }

    @Test void copyUnwrapsSoftLinesAndPreservesHardBreaksAndWideText() {
        try (var t = GhosttyTerminal.create(6, 4)) {
            t.write("abcd界ef\r\nnext");
            var s = t.selection();
            assertEquals("", s.text());
            s.start(1, 0, Selection.Unit.CELL);
            assertTrue(s.extendTo(3, 2));
            assertEquals("bcd界ef\nnext", s.text());
            assertEquals("bcd界ef\nnext", s.text());
            s.start(3, 2, Selection.Unit.CELL);
            s.extendTo(1, 0);
            assertEquals("bcd界ef\nnext", s.text());
            s.clear();
            assertEquals("", s.text());
            assertFalse(s.extendTo(0, 0));
        }
    }

    @Test void wordLineAndKeyboardUseTerminalBoundaries() {
        try (var t = GhosttyTerminal.create(10, 4)) {
            t.write("one two three");
            var s = t.selection();
            s.start(5, 0, Selection.Unit.WORD);
            assertEquals("two", s.text());
            assertTrue(s.adjust(Selection.Adjust.LEFT));
            assertEquals("tw", s.text());
            s.start(1, 1, Selection.Unit.LINE);
            assertEquals("one two three", s.text());
            assertThrows(IndexOutOfBoundsException.class, () -> s.extendTo(65536, 0));
        }
    }

    @Test void eitherHalfOfAWideCellCopiesItsWholeGrapheme() {
        try (var t = GhosttyTerminal.create(10, 3)) {
            t.write("x界e\u0301");
            var s = t.selection();
            s.start(1, 0, Selection.Unit.CELL);
            assertEquals("界", s.text());
            s.start(2, 0, Selection.Unit.CELL);
            assertEquals("界", s.text());
            s.extendTo(3, 0);
            assertEquals("界e\u0301", s.text());
        }
    }

    @Test void selectAllIncludesHistoryWithoutScrolling() {
        try (var t = GhosttyTerminal.create(10, 3)) {
            t.write("zero\r\none\r\ntwo\r\nthree\r\nfour");
            var s = t.selection();
            var history = t.scrollback();
            s.selectAll();
            assertEquals("zero\none\ntwo\nthree\nfour", s.text());
            assertTrue(history.viewportAtBottom());
        }
    }

    @Test void endpointsPreserveDirectionAndUseScreenRatherThanViewportRows() {
        try (var t = GhosttyTerminal.create(10, 3)) {
            t.write("zero\r\none\r\ntwo\r\nthree\r\nfour");
            var s = t.selection();
            assertNull(s.endpoints());
            s.start(3, 2, Selection.Unit.CELL);
            t.scrollback().scrollToTop();
            s.extendTo(1, 0);
            var endpoints = s.endpoints();
            assertEquals(new Point(PointTag.SCREEN, 3, 4), endpoints.start());
            assertEquals(new Point(PointTag.SCREEN, 1, 0), endpoints.end());
            t.scrollback().scrollToBottom();
            assertEquals(endpoints, s.endpoints());
            assertTrue(s.adjust(Selection.Adjust.RIGHT));
            assertEquals(new Point(PointTag.SCREEN, 2, 0), s.endpoints().end());
            assertTrue(t.scrollback().viewportAtBottom());
            s.clear();
            assertNull(s.endpoints());
            assertEquals(new Point(PointTag.SCREEN, 1, 0), endpoints.end());
        }
    }

    @Test void anchorStaysInHistoryWhenTheViewportMoves() {
        try (var t = GhosttyTerminal.create(10, 3)) {
            t.write("zero\r\none\r\ntwo\r\nthree\r\nfour");
            var s = t.selection();
            t.scrollback().scrollToTop();
            s.start(0, 0, Selection.Unit.CELL);
            t.scrollback().scrollToBottom();
            s.extendTo(3, 2);
            assertEquals("zero\none\ntwo\nthree\nfour", s.text());
            t.write("\r\nfive");
            assertEquals("zero\none\ntwo\nthree\nfour", s.text());
        }
    }
}
