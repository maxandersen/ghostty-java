package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.TerminalInput;

/** An OSC 8 hit. Label and raw target are untrusted. Coordinates are zero-based viewport
 * cells; bounds are inclusive and modifiers use {@link TerminalInput} masks. */
public record TerminalLink(String label, String target, int column, int row, int modifiers, boolean truncated,
                           int startColumn, int startRow, int endColumn, int endRow) {
    /** Attach gesture modifiers to a cached hit without scanning the frame again. */
    public TerminalLink withModifiers(int modifiers) {
        return new TerminalLink(label, target, column, row, modifiers, truncated, startColumn, startRow, endColumn, endRow);
    }

    @FunctionalInterface
    public interface VisibleCells {
        boolean contains(int column, int row);
    }

    /** Look up a cell in a captured frame. Returns null for a miss or stale frame. */
    public static TerminalLink at(RenderState state, int column, int row, int modifiers) {
        return at(state, column, row, modifiers, (x, y) -> true);
    }

    public static TerminalLink at(RenderState state, int column, int row, int modifiers, VisibleCells visible) {
        if (state.isClosed()) return null;
        int cols = state.columns(), rows = state.rows();
        if (column < 0 || column >= cols || row < 0 || row >= rows) return null;
        var width = state.row(row).cell(column).width();
        if (width == CellWidth.SPACER_HEAD) return null;
        int start = width == CellWidth.SPACER_TAIL ? column - 1 : column;
        if (start < 0) return null;
        String target = state.hyperlinkAt(start, row).orElse(null);
        if (target == null) return null;

        // Bound native URI copies even if a child links the whole screen to a very long target.
        int radius = Math.min(256, 32768 / Math.max(1, target.length()));
        var label = new StringBuilder();
        int left = start, top = row, right = start, bottom = row;
        boolean truncated = false;
        for (int direction : new int[]{-1, 1}) {
            int x = start, y = row;
            for (int distance = 0; ; distance++) {
                if (x < 0) {
                    if (!state.row(y).wrapContinuation()) break;
                    if (--y < 0) { truncated = true; break; }
                    x = cols - 1;
                } else if (x >= cols) {
                    if (!state.row(y).wrapped()) break;
                    if (++y == rows) { truncated = true; break; }
                    x = 0;
                }
                if (distance > radius) {
                    truncated = true;
                    break;
                }
                var cell = state.row(y).cell(x);
                if (cell.width() == CellWidth.SPACER_TAIL || cell.width() == CellWidth.SPACER_HEAD) {
                    x += direction;
                    continue;
                }
                if (!cell.hasHyperlink() || (distance != 0 && !target.equals(state.hyperlinkAt(x, y).orElse(null)))) break;
                boolean wide = cell.width() == CellWidth.WIDE;
                if (!visible.contains(x, y) || (wide && !visible.contains(x + 1, y)) || cell.style().invisible()
                        || cell.isEmpty() || cell.codePoint() == 0x10eeee) {
                    if (distance == 0) return null;
                    truncated = true;
                    break;
                }
                if (direction < 0) {
                    left = x;
                    top = y;
                    label.insert(0, cell.text());
                } else {
                    right = wide ? x + 1 : x;
                    bottom = y;
                    if (distance != 0) label.append(cell.text());
                }
                x += direction;
            }
        }
        // Output may have changed the live grid during the scan.
        if (!target.equals(state.hyperlinkAt(start, row).orElse(null))) return null;
        return new TerminalLink(label.toString(), target, column, row, modifiers, truncated,
                left, top, right, bottom);
    }
}
