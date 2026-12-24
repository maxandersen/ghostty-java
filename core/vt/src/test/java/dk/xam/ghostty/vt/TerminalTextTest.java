package dk.xam.ghostty.vt;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TerminalTextTest {
    GhosttyTerminal t;
    RenderState rs;

    @BeforeEach
    void setUp() {
        t = GhosttyTerminal.create(80, 24);
        rs = t.createRenderState();
    }

    @AfterEach
    void tearDown() {
        t.close();
    }

    String row(int i) {
        rs.update();
        return rs.row(i).text();
    }

    @Test
    void exampleA() {
        t.write("Hello \u001b[32mGhostty\u001b[0m!");
        assertEquals("Hello Ghostty!", row(0));
        assertEquals(new TerminalColor.Palette(2), rs.row(0).cell(6).style().foreground());
        assertEquals(CellStyle.DEFAULT, rs.row(0).cell(0).style());
    }

    @Test
    void asciiAndCursor() {
        t.write("abc\r\ndef");
        assertEquals("abc", row(0));
        assertEquals("def", row(1));
        assertEquals("", row(2));
        assertEquals(3, t.cursorX());
        assertEquals(1, t.cursorY());
        Cursor c = rs.cursor();
        assertTrue(c.inViewport());
        assertEquals(3, c.x());
        assertEquals(1, c.y());
        assertTrue(c.visible());
    }

    @Test
    void explicitSpacesAreKeptTrailingEmptyCellsDropped() {
        t.write("a  ");
        assertEquals("a  ", row(0));
        t.write("\u001b[10Gz");
        assertEquals("a  " + "      z", row(0)); // cells 3..8 never written -> spaces, z at col 9
    }

    @Test
    void fragmentedEscapeSequencesAtEveryBoundary() {
        byte[] seq = "\u001b[1;38;2;1;2;3mX\u001b]2;ti\u001b\\\u001b[0mY".getBytes(StandardCharsets.UTF_8);
        for (int split = 0; split <= seq.length; split++) {
            t.reset();
            t.write(seq, 0, split);
            t.write(seq, split, seq.length - split);
            assertEquals("XY", row(0), "split at " + split);
            TerminalCell x = rs.row(0).cell(0);
            assertTrue(x.style().bold());
            assertEquals(0x010203, x.foregroundRgb());
            assertEquals(CellStyle.DEFAULT, rs.row(0).cell(1).style());
            assertEquals("ti", t.title());
        }
    }

    @Test
    void byteByByteWrites() {
        byte[] seq = "\u001b[31mred\u001b[0m \u20ac\uD83D\uDE00".getBytes(StandardCharsets.UTF_8);
        for (byte b : seq) t.write(new byte[]{b});
        assertEquals("red \u20ac\uD83D\uDE00", row(0));
        assertEquals(new TerminalColor.Palette(1), rs.row(0).cell(0).style().foreground());
    }

    @Test
    void fragmentedUtf8() {
        byte[] e = "é€\uD83D\uDE00".getBytes(StandardCharsets.UTF_8); // 2 + 3 + 4 bytes
        for (int split = 1; split < e.length; split++) {
            t.reset();
            t.write(e, 0, split);
            t.write(e, split, e.length - split);
            assertEquals("é€\uD83D\uDE00", row(0), "split at " + split);
        }
    }

    @Test
    void graphemeDefaultRespectsApplicationsAndSurvivesReset() {
        t.setDefaultMode(TerminalMode.GRAPHEME_CLUSTER, true);
        t.write("👩");
        t.write("\u200d💻X");
        assertEquals(3, t.cursorX());
        assertEquals("👩‍💻X", row(0));
        assertEquals("👩‍💻", rs.row(0).cell(0).text());
        assertEquals("X", rs.row(0).cell(2).text());
        t.write("\033[?2027l");
        assertFalse(t.mode(TerminalMode.GRAPHEME_CLUSTER));
        t.reset();
        assertTrue(t.mode(TerminalMode.GRAPHEME_CLUSTER));
    }

    @Test
    void combiningMarksStayInOneCell() {
        t.write("e\u0301x");
        rs.update();
        TerminalCell c = rs.row(0).cell(0);
        assertEquals("e\u0301", c.text());
        assertArrayEquals(new int[]{'e', 0x301}, c.codePoints());
        assertEquals("x", rs.row(0).cell(1).text());
        assertEquals("e\u0301x", rs.row(0).text());
    }

    @Test
    void wideCells() {
        t.write("中a");
        rs.update();
        TerminalRow r = rs.row(0);
        assertEquals(CellWidth.WIDE, r.cell(0).width());
        assertEquals(CellWidth.SPACER_TAIL, r.cell(1).width());
        assertEquals("", r.cell(1).text());
        assertEquals("a", r.cell(2).text());
        assertEquals("中a", r.text());
        assertEquals(3, t.cursorX());
    }

    @Test
    void wideCharacterWrappingLeavesSpacerHead() {
        try (GhosttyTerminal small = GhosttyTerminal.create(5, 3); RenderState r = small.createRenderState()) {
            small.write("abcd中");
            r.update();
            assertEquals(CellWidth.SPACER_HEAD, r.row(0).cell(4).width());
            assertEquals("abcd", r.row(0).text());
            assertEquals("中", r.row(1).text());
            assertTrue(r.row(0).wrapped());
        }
    }

    @Test
    void wrapping() {
        try (GhosttyTerminal small = GhosttyTerminal.create(10, 4); RenderState r = small.createRenderState()) {
            small.write("0123456789ABCDE");
            r.update();
            assertEquals("0123456789", r.row(0).text());
            assertEquals("ABCDE", r.row(1).text());
            assertTrue(r.row(0).wrapped());
            assertFalse(r.row(1).wrapped());
        }
    }

    @Test
    void forEachCellVisitsEveryColumnWithoutRetainingViews() {
        t.write("hi");
        rs.update();
        List<String> seen = new ArrayList<>();
        CellView[] leaked = new CellView[1];
        rs.row(0).forEachCell(c -> {
            if (c.column() < 3) seen.add(c.column() + ":" + c.text() + ":" + c.hasText());
            leaked[0] = c;
        });
        assertEquals(List.of("0:h:true", "1:i:true", "2::false"), seen);
        assertThrows(StaleViewException.class, () -> leaked[0].codePoint());
        int[] count = {0};
        rs.forEachRow(row -> count[0]++);
        assertEquals(24, count[0]);
    }

    @Test
    void rowIdsTrackScrolling() {
        try (GhosttyTerminal small = GhosttyTerminal.create(10, 3); RenderState r = small.createRenderState()) {
            small.write("a\r\nb\r\nc");
            r.update();
            RowId b = r.row(1).id();
            small.write("\r\nd");
            r.update();
            assertEquals("b", r.row(0).text());
            assertEquals(b, r.row(0).id());
        }
    }

    @Test
    void hyperlinks() {
        t.write("\u001b]8;;https://example.com\u001b\\link\u001b]8;;\u001b\\ plain");
        rs.update();
        assertTrue(rs.row(0).cell(0).hasHyperlink());
        assertFalse(rs.row(0).cell(6).hasHyperlink());
        assertEquals("https://example.com", t.hyperlinkAt(0, 0).orElseThrow());
        assertTrue(t.hyperlinkAt(6, 0).isEmpty());
        assertEquals("https://example.com", rs.hyperlinkAt(0, 0).orElseThrow());
        t.write("\r\033]8;;https://other.example\007link\033]8;;\007");
        assertTrue(rs.hyperlinkAt(0, 0).isEmpty());
        rs.update();
        assertEquals("https://other.example", rs.hyperlinkAt(0, 0).orElseThrow());
        t.scrollback().scrollToTop();
        assertTrue(rs.hyperlinkAt(0, 0).isEmpty());
    }

    @Test
    void titleAndPwd() {
        t.write("\u001b]2;my title\u0007\u001b]7;file://host/tmp\u0007");
        assertEquals("my title", t.title());
        assertTrue(t.pwd().contains("/tmp"), t.pwd());
    }

    @Test
    void alternateScreen() {
        t.write("main");
        t.write("\u001b[?1049halt");
        assertEquals(Screen.ALTERNATE, t.activeScreen());
        assertTrue(t.mode(TerminalMode.ALT_SCREEN_SAVE_CURSOR_CLEAR_ENTER));
        assertEquals("    alt", row(0), "1049 saves the cursor but keeps its position");
        t.write("\u001b[?1049l");
        assertEquals(Screen.PRIMARY, t.activeScreen());
        assertEquals("main", row(0));
    }

    @Test
    void segmentWrites() {
        try (var arena = java.lang.foreign.Arena.ofConfined()) {
            var seg = arena.allocateFrom("native", StandardCharsets.US_ASCII);
            t.write(seg.asSlice(0, 6));
        }
        t.write(java.lang.foreign.MemorySegment.ofArray(" heap".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("native heap", row(0));
    }

    @Test
    void largeWriteIsChunked() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 20000; i++) sb.append("line ").append(i).append("\r\n");
        t.write(sb.toString()); // > 64 KiB
        assertEquals("line 19999", row(22));
    }
}
