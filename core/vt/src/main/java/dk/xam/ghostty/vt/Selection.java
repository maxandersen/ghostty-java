package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyPointCoordinate;
import dk.xam.ghostty.vt.ffm.generated.GhosttySelection;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalSelectLineOptions;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalSelectWordOptions;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

import static dk.xam.ghostty.vt.GhosttyException.check;
import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * The terminal owns and tracks the selected cells. Viewport coordinates are
 * zero-based and inclusive. Native snapshots never escape the terminal lock.
 */
public final class Selection {
    public enum Unit { CELL, WORD, LINE, RECTANGLE }
    public enum Adjust { LEFT, RIGHT, UP, DOWN, HOME, END, PAGE_UP, PAGE_DOWN, BEGINNING_OF_LINE, END_OF_LINE }

    private final GhosttyTerminal t;

    Selection(GhosttyTerminal terminal) { t = terminal; }

    /** Replace the selection. RECTANGLE starts a one-cell block; extendTo moves its opposite corner. */
    public void start(int column, int row, Unit unit) {
        t.enter();
        try (var a = Arena.ofConfined()) {
            var s = GhosttySelection.allocate(a);
            var ref = GhosttySelection.start(s);
            t.viewportCell(a, column, row, ref);
            int result = switch (unit) {
                case CELL, RECTANGLE -> {
                    GhosttySelection.rectangle(s, unit == Unit.RECTANGLE);
                    GhosttySelection.end(s, ref);
                    yield GHOSTTY_SUCCESS();
                }
                case WORD -> {
                    var opts = GhosttyTerminalSelectWordOptions.allocate(a);
                    GhosttyTerminalSelectWordOptions.size(opts, opts.byteSize());
                    GhosttyTerminalSelectWordOptions.ref(opts, ref);
                    yield ghostty_terminal_select_word(t.handle(), opts, s);
                }
                case LINE -> {
                    var opts = GhosttyTerminalSelectLineOptions.allocate(a);
                    GhosttyTerminalSelectLineOptions.size(opts, opts.byteSize());
                    GhosttyTerminalSelectLineOptions.ref(opts, ref);
                    yield ghostty_terminal_select_line(t.handle(), opts, s);
                }
            };
            if (result == GHOSTTY_NO_VALUE()) install(MemorySegment.NULL);
            else {
                check(result, "ghostty_terminal_select_" + unit);
                install(s);
            }
        } finally { t.exit(); }
    }

    /** Select all content on the active screen, including history, without moving the viewport. */
    public void selectAll() {
        t.enter();
        try (var a = Arena.ofConfined()) {
            var selection = GhosttySelection.allocate(a);
            int result = ghostty_terminal_select_all(t.handle(), selection);
            if (result == GHOSTTY_NO_VALUE()) install(MemorySegment.NULL);
            else {
                check(result, "ghostty_terminal_select_all");
                install(selection);
            }
        } finally { t.exit(); }
    }

    /** Inclusive endpoints in selection order, not sorted into reading order. */
    public record Endpoints(Point start, Point end) {}

    /**
     * Snapshot both endpoints in {@link PointTag#SCREEN} coordinates, or null if nothing is selected.
     * The coordinates do not track later writes, history eviction or reflow.
     */
    public Endpoints endpoints() {
        t.enter();
        try (var a = Arena.ofConfined()) {
            var s = current(a);
            if (s == null) return null;
            var out = GhosttyPointCoordinate.allocate(a);
            return new Endpoints(point(GhosttySelection.start(s), out), point(GhosttySelection.end(s), out));
        } finally { t.exit(); }
    }

    private Point point(MemorySegment ref, MemorySegment out) {
        check(ghostty_terminal_point_from_grid_ref(t.handle(), ref, GHOSTTY_POINT_TAG_SCREEN(), out),
                "ghostty_terminal_point_from_grid_ref");
        return new Point(PointTag.SCREEN, Short.toUnsignedInt(GhosttyPointCoordinate.x(out)),
                Integer.toUnsignedLong(GhosttyPointCoordinate.y(out)));
    }

    /** Move the end without losing an anchor that has scrolled out of view. */
    public boolean extendTo(int column, int row) {
        t.enter();
        try (var a = Arena.ofConfined()) {
            var s = current(a);
            if (s == null) return false;
            t.viewportCell(a, column, row, GhosttySelection.end(s));
            install(s);
            return true;
        } finally { t.exit(); }
    }

    /** Extend an existing selection using Ghostty's keyboard movement semantics. */
    public boolean adjust(Adjust adjustment) {
        t.enter();
        try (var a = Arena.ofConfined()) {
            var s = current(a);
            if (s == null) return false;
            check(ghostty_terminal_selection_adjust(t.handle(), s, adjustment.ordinal()), "ghostty_terminal_selection_adjust");
            install(s);
            return true;
        } finally { t.exit(); }
    }

    public void clear() {
        t.enter();
        try { install(MemorySegment.NULL); }
        finally { t.exit(); }
    }

    /** Copy plain text without clearing the selection. Returns "" if nothing is selected. */
    public String text() {
        t.enter();
        try (var a = Arena.ofConfined()) {
            var s = current(a);
            if (s == null) return "";
            var out = a.allocate(C_POINTER);
            check(ghostty_formatter_terminal_new(MemorySegment.NULL, out, t.handle()), "ghostty_formatter_terminal_new");
            var formatter = out.get(C_POINTER, 0);
            try {
                var yes = a.allocateFrom(JAVA_BYTE, (byte) 1);
                check(ghostty_formatter_set(formatter, GHOSTTY_FORMATTER_OPT_UNWRAP(), yes), "formatter unwrap");
                check(ghostty_formatter_set(formatter, GHOSTTY_FORMATTER_OPT_TRIM(), yes), "formatter trim");
                check(ghostty_formatter_set(formatter, GHOSTTY_FORMATTER_OPT_SELECTION(), s), "formatter selection");
                var len = a.allocate(JAVA_LONG);
                int r = ghostty_formatter_format_buf(formatter, MemorySegment.NULL, 0, len);
                if (r != GHOSTTY_OUT_OF_SPACE()) check(r, "ghostty_formatter_format_buf");
                if (len.get(JAVA_LONG, 0) == 0) return "";
                var buf = a.allocate(len.get(JAVA_LONG, 0));
                check(ghostty_formatter_format_buf(formatter, buf, buf.byteSize(), len), "ghostty_formatter_format_buf");
                return new String(buf.asSlice(0, len.get(JAVA_LONG, 0)).toArray(JAVA_BYTE), StandardCharsets.UTF_8);
            } finally { ghostty_formatter_free(formatter); }
        } finally { t.exit(); }
    }

    private MemorySegment current(Arena a) {
        var s = GhosttySelection.allocate(a);
        int r = ghostty_terminal_get(t.handle(), GHOSTTY_TERMINAL_DATA_SELECTION(), s);
        if (r == GHOSTTY_NO_VALUE()) return null;
        check(r, "ghostty_terminal_get(SELECTION)");
        return s;
    }

    private void install(MemorySegment selection) {
        check(ghostty_terminal_set(t.handle(), GHOSTTY_TERMINAL_OPT_SELECTION(), selection), "ghostty_terminal_set(SELECTION)");
        t.selectionRevision++;
    }
}
