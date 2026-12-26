package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;

/** Whole cells and the pixel size of one cell, excluding padding and leftover space. */
public record TerminalSize(int columns, int rows, int cellWidthPx, int cellHeightPx) {
    public TerminalSize {
        if (columns < 1 || columns > 65535 || rows < 1 || rows > 65535
                || cellWidthPx < 1 || cellHeightPx < 1
                || (long) columns * cellWidthPx > Integer.MAX_VALUE
                || (long) rows * cellHeightPx > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid terminal size");
    }

    /** Round each scaled cell once so pixel reports and the grid agree at fractional scales. */
    public static TerminalSize scaled(int columns, int rows, double cellWidth, double cellHeight,
                                      double scaleX, double scaleY) {
        return new TerminalSize(columns, rows, Math.max(1, (int) Math.round(cellWidth * scaleX)),
                Math.max(1, (int) Math.round(cellHeight * scaleY)));
    }

    public int widthPx() { return columns * cellWidthPx; }
    public int heightPx() { return rows * cellHeightPx; }

    public void applyTo(GhosttyTerminal terminal) {
        terminal.resize(columns, rows, cellWidthPx, cellHeightPx);
    }
}
