package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.Selection;

/** One local pointer gesture per view. The selection itself belongs to the terminal. */
public final class SelectionGesture {
    private final GhosttyTerminal terminal;
    private boolean active, clearOnRelease;
    private int column, direction;

    public SelectionGesture(GhosttyTerminal terminal) {
        this.terminal = terminal;
    }

    public boolean active() { return active; }

    /** Start on a viewport cell. Double and triple clicks select a word and line. */
    public void press(int column, int row, int clicks) {
        var unit = switch (clicks) {
            case 2 -> Selection.Unit.WORD;
            case 3 -> Selection.Unit.LINE;
            default -> Selection.Unit.CELL;
        };
        terminal.selection().start(column, row, unit);
        active = true;
        direction = 0;
        clearOnRelease = unit == Selection.Unit.CELL;
    }

    /** Pass unclipped cell coordinates. True requests repeated scroll ticks from the host. */
    public boolean drag(int x, int y) {
        if (!active) return false;
        clearOnRelease = false;
        column = Math.clamp(x, 0, terminal.columns() - 1);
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
