package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.GhosttyTerminal;
import javafx.event.EventType;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static javafx.scene.input.MouseEvent.*;
import static org.junit.jupiter.api.Assertions.*;

class TerminalMouseTest {
    static MouseEvent pointer(EventType<MouseEvent> type, double x, double y) {
        return new MouseEvent(type, x, y, x, y,
                type == MOUSE_MOVED ? MouseButton.NONE : MouseButton.PRIMARY, 1,
                false, false, false, false, type == MOUSE_PRESSED || type == MOUSE_DRAGGED,
                false, false, false, false, false, null);
    }

    private static ScrollEvent wheel(double lines) {
        return new ScrollEvent(ScrollEvent.SCROLL, 15, 25, 15, 25,
                false, false, false, false, false, false, 0, lines * 20, 0, lines * 20,
                ScrollEvent.HorizontalTextScrollUnits.NONE, 0,
                ScrollEvent.VerticalTextScrollUnits.LINES, lines, 0, null);
    }

    @Test void pixelReportsAndCellQueriesUseTheSameCoordinateSpace() {
        try (var t = GhosttyTerminal.create(80, 24)) {
            var replies = new java.io.ByteArrayOutputStream();
            t.effects().onWritePty(replies::writeBytes);
            var mouse = new TerminalMouse(t, () -> {});
            t.resize(80, 24, 18, 36);
            mouse.resize(720, 432, 9, 18);
            t.write("\033[?1003h\033[?1016$p\033[16t\033[?1016h");
            assertEquals("\033[?1016;2$y\033[6;18;9t", replies.toString(UTF_8));
            assertEquals("\033[<35;90;180M", new String(mouse.encode(pointer(MOUSE_MOVED, 90, 180), false), UTF_8));
            assertEquals("\033[<35;91;180M", new String(mouse.encode(pointer(MOUSE_MOVED, 91, 180), false), UTF_8));
            replies.reset();
            mouse.resize(800, 480, 10, 20);
            t.write("\033[16t\033[14t");
            assertEquals("\033[6;20;10t\033[4;480;800t", replies.toString(UTF_8));
            assertEquals("\033[<65;15;25M", new String(mouse.encode(wheel(-1), false), UTF_8));
        }
    }

    @Test void localSelectionCanOverrideTrackingAndSurvivesRelease() {
        try (var t = GhosttyTerminal.create(12, 4)) {
            var mouse = new TerminalMouse(t, () -> {});
            mouse.resize(120, 80, 10, 20);
            t.write("hello world\033[?1002h\033[?1006h");
            for (var type : java.util.List.of(MOUSE_PRESSED, MOUSE_DRAGGED, MOUSE_RELEASED)) {
                var event = pointer(type, type == MOUSE_PRESSED ? 0 : 45, 5);
                assertNull(mouse.encode(event, type == MOUSE_PRESSED));
                assertTrue(mouse.select(event));
            }
            assertEquals("hello", t.selection().text());
            for (int count : new int[]{2, 3, 1}) {
                assertTrue(mouse.select(new MouseEvent(MOUSE_PRESSED, 65, 5, 65, 5, MouseButton.PRIMARY, count,
                        false, false, false, false, true, false, false, false, false, false, null)));
                assertTrue(mouse.select(pointer(MOUSE_RELEASED, 65, 5)));
                assertEquals(count == 2 ? "world" : count == 3 ? "hello world" : "", t.selection().text());
            }
        }
    }

    @Test void onlyReportedPressOwnsTheGesture() {
        try (var t = GhosttyTerminal.create(8, 4)) {
            var mouse = new TerminalMouse(t, () -> {});
            mouse.resize(80, 80, 10, 20);
            var press = pointer(MOUSE_PRESSED, 15, 25);
            var drag = pointer(MOUSE_DRAGGED, 25, 25);
            var release = pointer(MOUSE_RELEASED, 110, -5);
            assertNull(mouse.encode(press, false));
            t.write("\033[?1002h\033[?1006h");
            assertNull(mouse.encode(press, true));
            assertNull(mouse.encode(drag, false));
            assertNull(mouse.encode(release, false));
            assertEquals("\033[<0;2;2M", new String(mouse.encode(press, false), UTF_8));
            assertNull(mouse.encode(pointer(MOUSE_CLICKED, 15, 25), false));
            assertEquals("\033[<32;3;2M", new String(mouse.encode(drag, false), UTF_8));
            assertEquals(0, mouse.encode(pointer(MOUSE_DRAGGED, 27, 25), false).length);
            assertEquals("\033[<0;8;1m", new String(mouse.encode(release, true), UTF_8));
            mouse.encode(press, false);
            mouse.reset();
            assertNull(mouse.encode(release, false));
        }
    }

    @Test void resizeUpdatesClickDragReleaseAndWheelTogether() {
        try (var t = GhosttyTerminal.create(8, 4)) {
            var mouse = new TerminalMouse(t, () -> {});
            mouse.resize(80, 80, 10, 20);
            t.write("\033[?1002h\033[?1006h");
            t.resize(16, 8);
            mouse.resize(80, 80, 5, 10);
            assertEquals("\033[<0;4;3M", new String(mouse.encode(pointer(MOUSE_PRESSED, 15, 25), false), UTF_8));
            var drag = new MouseEvent(MOUSE_DRAGGED, 25, 25, 25, 25, MouseButton.NONE, 1,
                    false, true, false, false, true, false, false, false, false, false, null);
            assertEquals("\033[<48;6;3M", new String(mouse.encode(drag, false), UTF_8));
            assertEquals("\033[<0;6;3m", new String(mouse.encode(pointer(MOUSE_RELEASED, 25, 25), false), UTF_8));
            assertEquals("\033[<64;4;3M", new String(mouse.encode(wheel(1), false), UTF_8));
        }
    }

    private static ScrollEvent pixels(double delta, double total, boolean inertia) {
        return new ScrollEvent(ScrollEvent.SCROLL, 15, 25, 15, 25,
                false, false, false, false, false, inertia, 0, delta, 0, total, 40, 40,
                ScrollEvent.HorizontalTextScrollUnits.NONE, 0,
                ScrollEvent.VerticalTextScrollUnits.NONE, 0, 0, null);
    }

    @Test void aWheelTickIsIndependentOfFontHeightButTrackpadPixelsAccumulate() {
        try (var t = GhosttyTerminal.create(8, 4)) {
            var mouse = new TerminalMouse(t, () -> {});
            mouse.resize(80, 80, 10, 20);
            t.write("row\r\n".repeat(20));
            var history = t.scrollback();
            long bottom = history.scrollbar().offset();
            mouse.encode(pixels(40, 40, false), false);
            assertEquals(bottom - 1, history.scrollbar().offset());
            mouse.encode(pixels(120, 120, false), false);
            assertEquals(bottom - 4, history.scrollbar().offset());
            mouse.scrolling(true);
            mouse.encode(pixels(6, 6, false), false);
            mouse.scrolling(false);
            assertEquals(bottom - 4, history.scrollbar().offset());
            mouse.encode(pixels(14, 14, true), false);
            assertEquals(bottom - 5, history.scrollbar().offset());
            t.write("\033[?1000h\033[?1006h");
            assertEquals(0, mouse.encode(pixels(6, 48, false), false).length);
            assertEquals("\033[<65;2;2M", new String(mouse.encode(pixels(-40, -40, false), false), UTF_8));
            assertEquals(bottom - 5, history.scrollbar().offset());
        }
    }

    @Test void alternateScrollUsesApplicationCursorKeysOnlyWithoutMouseTracking() {
        try (var t = GhosttyTerminal.create(8, 4)) {
            var mouse = new TerminalMouse(t, () -> {});
            mouse.resize(80, 80, 10, 20);
            t.write("\033[?1049h\033[?1007h");
            assertEquals("\033[A\033[A", new String(mouse.encode(wheel(2), false), UTF_8));
            t.write("\033[?1h");
            assertEquals("\033OB", new String(mouse.encode(wheel(-1), false), UTF_8));
            assertEquals(0, mouse.encode(wheel(1), true).length);
            t.write("\033[?1000h\033[?1006h");
            assertEquals("\033[<64;2;2M", new String(mouse.encode(wheel(1), false), UTF_8));
            t.write("\033[?1000l\033[?1007l");
            assertEquals(0, mouse.encode(wheel(1), false).length);
            t.write("\033[?1007h\033[?1049l");
            assertEquals(0, mouse.encode(wheel(1), false).length);
        }
    }

    @Test void scrollHistoryOrReportWheelButNeverBoth() {
        try (var t = GhosttyTerminal.create(8, 4)) {
            var mouse = new TerminalMouse(t, () -> {});
            mouse.resize(80, 80, 10, 20);
            t.write("row\r\n".repeat(20));
            var history = t.scrollback();
            long bottom = history.scrollbar().offset();
            assertEquals(0, mouse.encode(wheel(2), false).length);
            assertEquals(bottom - 2, history.scrollbar().offset());
            t.write("\033[?1000h\033[?1006h");
            assertEquals("\033[<64;2;2M".repeat(2), new String(mouse.encode(wheel(2), false), UTF_8));
            assertEquals(0, mouse.encode(wheel(-0.5), false).length);
            assertEquals("\033[<65;2;2M", new String(mouse.encode(wheel(-0.5), false), UTF_8));
            assertEquals(bottom - 2, history.scrollbar().offset());
            assertEquals(0, mouse.encode(wheel(-1), true).length);
            assertEquals(bottom - 1, history.scrollbar().offset());
            t.write("\033[?1000l");
            assertEquals(0, mouse.encode(wheel(-1), false).length);
            assertTrue(history.viewportAtBottom());
        }
    }
}
