package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.Selection;

/** Keyboard selection and per-view pointer gestures. The selection itself belongs to the terminal. */
public final class SelectionGesture {
    public enum Shape { LINEAR, MARGIN, RECTANGLE }

    private final GhosttyTerminal terminal;
    private boolean margin;
    private boolean active, clearOnRelease;
    private int column, direction;

    public SelectionGesture(GhosttyTerminal terminal) {
        this.terminal = terminal;
    }

    /**
     * Extend the selection by keyboard and scroll only enough to reveal its moving end.
     * Returns false if there is no selection, so the host can pass the key to the program.
     * This does not require an active pointer gesture.
     */
    public static boolean adjustAndReveal(GhosttyTerminal terminal, Selection.Adjust adjustment) {
        return terminal.withLock(() -> {
            var selection = terminal.selection();
            if (!selection.adjust(adjustment)) return false;
            long row = selection.endpoints().end().row();
            var history = terminal.scrollback();
            var bar = history.scrollbar();
            if (row < bar.offset()) history.scrollToRow(row);
            else if (row >= bar.offset() + bar.length()) history.scrollToRow(row - bar.length() + 1);
            return true;
        });
    }

    public boolean active() { return active; }

    /** Start on a viewport cell. Double and triple clicks select a word and line. */
    public void press(int column, int row, int clicks) {
        press(column, row, clicks, Shape.LINEAR);
    }

    /** MARGIN fixes the left edge at the press column and takes each row through its end. */
    public void press(int column, int row, int clicks, Shape shape) {
        margin = shape == Shape.MARGIN;
        var unit = shape != Shape.LINEAR ? Selection.Unit.RECTANGLE : switch (clicks) {
            case 2 -> Selection.Unit.WORD;
            case 3 -> Selection.Unit.LINE;
            default -> Selection.Unit.CELL;
        };
        terminal.selection().start(column, row, unit);
        active = true;
        direction = 0;
        clearOnRelease = unit == Selection.Unit.CELL || unit == Selection.Unit.RECTANGLE;
    }

    /** Pass unclipped cell coordinates. True requests repeated scroll ticks from the host. */
    public boolean drag(int x, int y) {
        if (!active) return false;
        clearOnRelease = false;
        column = margin ? terminal.columns() - 1 : Math.clamp(x, 0, terminal.columns() - 1);
        int row = Math.clamp(y, 0, terminal.rows() - 1);
        direction = Integer.compare(y, row);
        if (!terminal.selection().extendTo(column, row)) direction = 0;
        return direction != 0;
    }

    /** Scroll one row while dragging outside the viewport. False stops the timer. */
    public boolean scroll() {
        if (direction == 0 || terminal.isClosed()) return false;
        var history = terminal.scrollback();
        var bar = history.scrollbar();
        if (direction < 0 ? bar.offset() == 0 : bar.atBottom()) return false;
        history.scrollBy(direction);
        return terminal.selection().extendTo(Math.min(column, terminal.columns() - 1),
                direction < 0 ? 0 : terminal.rows() - 1);
    }

    public void release() {
        if (active && clearOnRelease) terminal.selection().clear();
        reset();
    }

    /** Forget an unfinished gesture without clearing the shared selection. */
    public void reset() {
        active = false;
        direction = 0;
    }
}
