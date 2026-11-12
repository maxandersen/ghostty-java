package io.github.maxandersen.ghosttyvt;

import static io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyVt.*;

/**
 * Reusable, borrowed cursor over one cell, handed to {@link CellVisitor}s. Reading it outside the
 * visitor, or after the render state changes, throws {@link StaleViewException}. Primitive
 * accessors do not allocate; {@link #text()}, {@link #codePoints()}, {@link #style()} and
 * {@link #toCell()} return owned copies.
 */
public final class CellView {
    private final RenderState rs;
    private long gen = -1;
    private int row, column;
    private long raw;
    private boolean rawValid;

    CellView(RenderState rs) {
        this.rs = rs;
    }

    void bind(long gen, int row, int column) {
        this.gen = gen;
        this.row = row;
        this.column = column;
        this.rawValid = false;
    }

    private void at() {
        if (!rs.lock.isHeldByCurrentThread()) {
            throw new StaleViewException("CellView used outside of forEachCell");
        }
        rs.checkGeneration(gen);
        rs.seekCell(row, column);
    }

    private long raw() {
        at();
        if (!rawValid) {
            raw = rs.cellRaw();
            rawValid = true;
        }
        return raw;
    }

    public int row() { return row; }
    public int column() { return column; }

    /** Base code point, 0 if the cell has no text. */
    public int codePoint() {
        return rs.cellRawInt(raw(), GHOSTTY_CELL_DATA_CODEPOINT(), "CODEPOINT");
    }

    public boolean hasText() {
        return rs.cellRawBool(raw(), GHOSTTY_CELL_DATA_HAS_TEXT(), "HAS_TEXT");
    }

    /** Number of code points in the grapheme cluster (0 if empty). */
    public int graphemeLength() {
        at();
        return rs.graphemeCount();
    }

    public CellWidth width() {
        return CellWidth.of(rs.cellRawInt(raw(), GHOSTTY_CELL_DATA_WIDE(), "WIDE"));
    }

    public boolean hasStyling() {
        return rs.cellRawBool(raw(), GHOSTTY_CELL_DATA_HAS_STYLING(), "HAS_STYLING");
    }

    public boolean hasHyperlink() {
        return rs.cellRawBool(raw(), GHOSTTY_CELL_DATA_HAS_HYPERLINK(), "HAS_HYPERLINK");
    }

    /** Raw {@code GhosttyStyleFlags}; test with {@link CellStyle#BOLD} etc. */
    public int styleFlags() {
        if (!hasStyling()) return 0;
        at();
        return Short.toUnsignedInt(rs.cellStyleFlags());
    }

    /** Resolved foreground 0xRRGGBB (palette looked up), or -1 for the default. */
    public int foregroundRgb() {
        at();
        return rs.cellColor(GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_FG_COLOR(), "FG_COLOR");
    }

    /** Resolved background 0xRRGGBB, or -1 for the default. */
    public int backgroundRgb() {
        at();
        return rs.cellColor(GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_BG_COLOR(), "BG_COLOR");
    }

    public boolean selected() {
        at();
        return rs.cellBool(GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_SELECTED(), "SELECTED");
    }

    /** Owned grapheme text ("" if empty). Allocates. */
    public String text() {
        at();
        return rs.graphemeString();
    }

    /** Owned grapheme code points. Allocates. */
    public int[] codePoints() {
        at();
        return rs.graphemeCodePoints();
    }

    /** Owned style. Allocates unless the cell is unstyled. */
    public CellStyle style() {
        if (!hasStyling()) return CellStyle.DEFAULT;
        at();
        return rs.cellStyle();
    }

    /** Owned snapshot of everything about this cell. */
    public TerminalCell toCell() {
        int[] cps = codePoints();
        return new TerminalCell(column, text(), cps, width(), style(), foregroundRgb(), backgroundRgb(),
                hasHyperlink(), selected());
    }

    @Override
    public String toString() {
        return "CellView[" + row + "," + column + "]";
    }
}
