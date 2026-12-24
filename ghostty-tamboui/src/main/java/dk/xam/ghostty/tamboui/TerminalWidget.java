package dk.xam.ghostty.tamboui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Style;
import dev.tamboui.widget.Widget;
import dk.xam.ghostty.vt.CellStyle;
import dk.xam.ghostty.vt.CellView;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.Cursor;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderColors;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.Underline;

/**
 * A fixed-grid view of a caller-owned terminal. Reuse one widget across frames and close it
 * when detached. Render and close on the UI thread; terminal writes may run elsewhere.
 * The host owns focus, input, cursor placement and terminal resizing.
 */
public final class TerminalWidget implements Widget, AutoCloseable {
    private final RenderState state;
    private Cursor cursor;

    /** Attaches a view without taking ownership of the terminal. */
    public TerminalWidget(GhosttyTerminal terminal) {
        state = terminal.createRenderState();
    }

    /** The last captured cursor in terminal coordinates, or null before the first capture. */
    public Cursor cursor() {
        return cursor;
    }

    /** Capture even an unterminated synchronized frame at EOF, then render as usual. */
    public void finishOutput() {
        state.update();
        cursor = state.cursor();
    }

    /** Draw the viewport at the area's origin, clipping rather than reflowing its contents. */
    @Override public void render(Rect area, Buffer buffer) {
        Rect clip = area.intersection(buffer.area());
        if (clip.isEmpty()) return;
        if (state.updateIfReady()) cursor = state.cursor();
        buffer.clear(clip);
        if (cursor == null) return; // First frame is still inside a synchronized update.

        // TamboUI may supply a fresh buffer even when the terminal has no dirty rows.
        RenderColors colors = state.colors();
        Style defaults = Style.EMPTY.fg(rgb(colors.foreground())).bg(rgb(colors.background()));
        Cell blank = new Cell(" ", defaults);
        int end = Math.min(state.rows(), clip.bottom() - area.y());
        for (int row = clip.top() - area.y(); row < end; row++) {
            int y = area.y() + row;
            state.row(row).forEachCell(cell -> {
                int x = area.x() + cell.column();
                if (x < clip.left() || x >= clip.right()) return;
                CellWidth width = cell.width();
                if (width == CellWidth.SPACER_TAIL) {
                    buffer.set(x, y, x == clip.left() ? blank : Cell.CONTINUATION);
                    return;
                }
                Style style = style(cell, defaults);
                boolean clipped = width == CellWidth.WIDE && x + 1 == clip.right();
                if (clipped || !cell.hasText()) {
                    buffer.set(x, y, style == defaults ? blank : new Cell(" ", style));
                } else {
                    buffer.set(x, y, new Cell(cell.text(), style));
                }
            });
        }
        state.clean();
    }

    private static Style style(CellView cell, Style defaults) {
        Style style = defaults;
        int flags = cell.styleFlags();
        if (cell.selected()) {
            style = defaults.reversed();
        } else {
            int fg = cell.foregroundRgb(), bg = cell.backgroundRgb();
            if (fg >= 0) style = style.fg(rgb(fg));
            if (bg >= 0) style = style.bg(rgb(bg));
            if ((flags & CellStyle.INVERSE) != 0) style = style.reversed();
        }
        if ((flags & CellStyle.BOLD) != 0) style = style.bold();
        if ((flags & CellStyle.FAINT) != 0) style = style.dim();
        if ((flags & CellStyle.ITALIC) != 0) style = style.italic();
        if ((flags & CellStyle.BLINK) != 0) style = style.slowBlink();
        if ((flags & CellStyle.INVISIBLE) != 0) style = style.hidden();
        if ((flags & CellStyle.STRIKETHROUGH) != 0) style = style.crossedOut();
        if (CellStyle.underline(flags) != Underline.NONE) style = style.underlined();
        return style;
    }

    private static Color rgb(int packed) {
        return Color.rgb(packed >>> 16, packed >>> 8 & 255, packed & 255);
    }

    /** Release the render state, leaving the terminal open. */
    @Override public void close() {
        state.close();
    }
}
