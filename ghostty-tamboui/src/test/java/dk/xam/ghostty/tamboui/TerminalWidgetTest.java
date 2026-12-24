package dk.xam.ghostty.tamboui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Modifier;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.Selection;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalWidgetTest {
    @Test void drawsTheFinalScreenInsideItsPanelAndSurvivesFreshBuffers() {
        try (var t = GhosttyTerminal.create(8, 2); var view = new TerminalWidget(t)) {
            t.setDefaultColors(0xaabbcc, 0x112233);
            t.write("working\r\033[2K\033[1;3;4;38;2;12;34;56;48;2;7;8;9mOK\033[0m");
            var area = new Rect(3, 2, 10, 3);
            var border = new Cell("#", Style.EMPTY);
            for (int i = 0; i < 2; i++) {
                var buffer = Buffer.filled(Rect.of(14, 6), border);
                Frame.forTesting(buffer).renderWidget(view, area);
                assertEquals(border, buffer.get(2, 2));
                assertEquals(border, buffer.get(13, 4));
                assertEquals(Cell.EMPTY, buffer.get(12, 4));
                assertEquals(new Cell("O", Style.EMPTY.fg(Color.rgb(12, 34, 56)).bg(Color.rgb(7, 8, 9))
                        .bold().italic().underlined()), buffer.get(3, 2));
                assertEquals("K", buffer.get(4, 2).symbol());
                assertEquals(" ", buffer.get(5, 2).symbol());
                assertEquals(Color.rgb(17, 34, 51), buffer.get(5, 3).style().bg().orElseThrow());
                assertEquals(2, view.cursor().x());
            }
        }
    }

    @Test void preservesClustersAndNeverDrawsHalfAWideGlyph() {
        try (var t = GhosttyTerminal.create(8, 1); var view = new TerminalWidget(t)) {
            t.write("e\u0301界X");
            var full = Buffer.empty(Rect.of(8, 1));
            view.render(full.area(), full);
            assertEquals("e\u0301", full.get(0, 0).symbol());
            assertEquals("界", full.get(1, 0).symbol());
            assertTrue(full.get(2, 0).isContinuation());
            assertEquals("X", full.get(3, 0).symbol());

            var left = Buffer.empty(new Rect(2, 0, 3, 1));
            view.render(full.area(), left);
            assertEquals(" ", left.get(2, 0).symbol());
            assertEquals("X", left.get(3, 0).symbol());
            var right = Buffer.empty(Rect.of(4, 1));
            view.render(Rect.of(2, 1), right);
            assertEquals(" ", right.get(1, 0).symbol());
            assertEquals(Cell.EMPTY, right.get(2, 0));
            assertEquals(8, t.columns());
        }
    }

    @Test void repaintsOverWideTextAndResolvesPaletteChanges() {
        try (var t = GhosttyTerminal.create(5, 1); var view = new TerminalWidget(t)) {
            var buffer = Buffer.empty(Rect.of(5, 1));
            t.write("界\033[31;7;9mX");
            view.render(buffer.area(), buffer);
            var before = buffer.get(2, 0).style();
            assertTrue(before.effectiveModifiers().containsAll(java.util.Set.of(Modifier.REVERSED, Modifier.CROSSED_OUT)));
            t.write("\033[0m\rAB\033]4;1;#123456\007");
            view.render(buffer.area(), buffer);
            assertEquals("B", buffer.get(1, 0).symbol());
            assertEquals(Color.rgb(0x12, 0x34, 0x56), buffer.get(2, 0).style().fg().orElseThrow());
        }
    }

    @Test void waitsForSynchronizedOutputAndCanFlushAtEof() {
        try (var t = GhosttyTerminal.create(4, 1); var view = new TerminalWidget(t)) {
            var buffer = Buffer.empty(Rect.of(4, 1));
            t.write("\033[?2026hA");
            view.render(buffer.area(), buffer);
            assertNull(view.cursor());
            t.write("\033[?2026l");
            view.render(buffer.area(), buffer);
            assertEquals("A", buffer.get(0, 0).symbol());
            t.write("\033[?2026h\rB");
            buffer.clear();
            view.render(buffer.area(), buffer);
            assertEquals("A", buffer.get(0, 0).symbol());
            view.finishOutput();
            view.render(buffer.area(), buffer);
            assertEquals("B", buffer.get(0, 0).symbol());
        }
    }

    @Test void selectionAndResizeBelongToTheTerminalNotTheView() {
        try (var t = GhosttyTerminal.create(6, 1)) {
            t.write("Hi");
            var buffer = Buffer.empty(Rect.of(6, 2));
            try (var view = new TerminalWidget(t)) {
                view.render(Rect.ZERO, buffer);
                t.selection().start(0, 0, Selection.Unit.CELL);
                t.selection().extendTo(1, 0);
                view.render(buffer.area(), buffer);
                assertTrue(buffer.get(0, 0).style().effectiveModifiers().contains(Modifier.REVERSED));
                t.selection().clear();
                t.resize(6, 2);
                view.render(buffer.area(), buffer);
                assertFalse(buffer.get(0, 0).style().effectiveModifiers().contains(Modifier.REVERSED));
            }
            t.write("\r\n!");
            try (var next = new TerminalWidget(t)) {
                next.render(buffer.area(), buffer);
                assertEquals("H", buffer.get(0, 0).symbol());
                assertEquals("!", buffer.get(0, 1).symbol());
            }
        }
    }
}
