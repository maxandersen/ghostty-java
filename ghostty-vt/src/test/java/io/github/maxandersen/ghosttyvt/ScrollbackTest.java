package io.github.maxandersen.ghosttyvt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScrollbackTest {

    @Test
    void viewportScrollingWithoutCopyingHistory() {
        try (GhosttyTerminal t = GhosttyTerminal.create(20, 5); RenderState rs = t.createRenderState()) {
            for (int i = 0; i < 30; i++) t.write("line " + i + "\r\n");
            Scrollback sb = t.scrollback();
            assertTrue(sb.scrollbackRows() > 0);
            assertEquals(sb.scrollbackRows() + 5, sb.totalRows());
            assertTrue(sb.viewportAtBottom());
            assertTrue(sb.scrollbar().atBottom());

            sb.scrollToTop();
            assertFalse(sb.viewportAtBottom());
            assertEquals(0, sb.scrollbar().offset());
            rs.update();
            assertEquals("line 0", rs.row(0).text());

            sb.scrollBy(2);
            rs.update();
            assertEquals("line 2", rs.row(0).text());

            sb.scrollToBottom();
            rs.update();
            assertEquals("line 29", rs.row(3).text());
            assertTrue(sb.viewportAtBottom());
        }
    }

    @Test
    void maxLinesLimitsHistory() {
        try (GhosttyTerminal t = GhosttyTerminal.create(20, 5)) {
            t.scrollback().setMaxLines(0);
            for (int i = 0; i < 30; i++) t.write("line " + i + "\r\n");
            assertTrue(t.scrollback().scrollbackRows() < 30, "rows: " + t.scrollback().scrollbackRows());
        }
    }
}
