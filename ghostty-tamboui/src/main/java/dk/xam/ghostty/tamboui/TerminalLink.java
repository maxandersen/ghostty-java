package dk.xam.ghostty.tamboui;

import dev.tamboui.layout.Rect;
import dev.tamboui.tui.event.KeyModifiers;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.RenderState;

/** An OSC 8 click. Coordinates are zero-based viewport cells, not outer screen coordinates.
 * Both the visible label and raw target come from the child and are untrusted. */
public record TerminalLink(String label, String target, int column, int row, KeyModifiers modifiers,
                           boolean truncated) {
    static TerminalLink at(RenderState state, Rect area, Rect clip, int column, int row, KeyModifiers modifiers) {
        int cols = state.columns(), rows = state.rows();
        if (column >= cols || row >= rows) return null;
        int start = column;
        if (state.row(row).cell(start).width() == CellWidth.SPACER_TAIL && start > 0) start--;
        String target = state.hyperlinkAt(start, row).orElse(null);
        if (target == null) return null;

        // Bound native URI copies even if a child links the whole screen to a very long target.
        int radius = Math.min(256, 32768 / Math.max(1, target.length()));
        var label = new StringBuilder();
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
                if (!cell.hasHyperlink() || !target.equals(state.hyperlinkAt(x, y).orElse(null))) break;
                boolean wide = cell.width() == CellWidth.WIDE;
                if (!clip.contains(area.x() + x, area.y() + y)
                        || (wide && area.x() + x + 1 >= clip.right()) || cell.style().invisible()
                        || cell.isEmpty() || cell.codePoint() == 0x10eeee) {
                    if (distance == 0) return null;
                    truncated = true;
                    break;
                }
                if (direction < 0) label.insert(0, cell.text());
                else if (distance != 0) label.append(cell.text());
                x += direction;
            }
        }
        // Output may have changed the live grid during the scan.
        if (!target.equals(state.hyperlinkAt(start, row).orElse(null))) return null;
        return new TerminalLink(label.toString(), target, column, row, modifiers, truncated);
    }
}
