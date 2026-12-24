package dk.xam.ghostty.vt;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;

/**
 * Borrowed view of one captured row. Cheap to create; every method re-validates against the
 * render state's generation and throws {@link StaleViewException} after the next
 * {@link RenderState#update()} or {@link RenderState#close()}.
 */
public final class TerminalRow {
    private final RenderState rs;
    private final long gen;
    private final int index;

    TerminalRow(RenderState rs, long gen, int index) {
        this.rs = rs;
        this.gen = gen;
        this.index = index;
    }

    /** Viewport row index (0 = top). */
    public int index() {
        return index;
    }

    private void enter() {
        rs.lock.lock();
        try {
            rs.checkGeneration(gen);
        } catch (RuntimeException e) {
            rs.lock.unlock();
            throw e;
        }
    }

    public int columns() {
        enter();
        try {
            return rs.columnsUnchecked();
        } finally {
            rs.lock.unlock();
        }
    }

    /** Native per-row dirty flag (meaningful when the global damage is PARTIAL). */
    public boolean dirty() {
        enter();
        try {
            return rs.rowBool(index, GHOSTTY_RENDER_STATE_ROW_DATA_DIRTY(), "ROW_DATA_DIRTY");
        } finally {
            rs.lock.unlock();
        }
    }

    /** Identity across updates; equal ids mean the same logical row (e.g. after scrolling). */
    public RowId id() {
        enter();
        try {
            return rs.rowId(index);
        } finally {
            rs.lock.unlock();
        }
    }

    /** Whether this row soft-wraps into the next one ({@code GHOSTTY_ROW_DATA_WRAP}). */
    public boolean wrapped() {
        return flag(GHOSTTY_ROW_DATA_WRAP());
    }

    /** Whether this row continues a soft wrap, including one above the viewport. */
    public boolean wrapContinuation() {
        return flag(GHOSTTY_ROW_DATA_WRAP_CONTINUATION());
    }

    private boolean flag(int key) {
        enter();
        try (var a = java.lang.foreign.Arena.ofConfined()) {
            long raw = rs.rowRaw(index);
            MemorySegment b = a.allocate(1);
            GhosttyException.check(ghostty_row_get(raw, key, b), "ghostty_row_get(flag)");
            return b.get(JAVA_BYTE, 0) != 0;
        } finally {
            rs.lock.unlock();
        }
    }

    /**
     * Owned text of the row. Wide-character spacer cells are skipped, cells with no text become a
     * space, and trailing cells with no text are dropped (explicitly written spaces are kept).
     */
    public String text() {
        enter();
        try {
            int cols = rs.columnsUnchecked();
            byte[] out = new byte[Math.max(16, cols * 2)];
            int len = 0, keep = 0;
            for (int x = 0; x < cols; x++) {
                rs.seekCell(index, x);
                long raw = rs.cellRaw();
                int wide = rs.cellRawInt(raw, GHOSTTY_CELL_DATA_WIDE(), "WIDE");
                if (wide == GHOSTTY_CELL_WIDE_SPACER_TAIL() || wide == GHOSTTY_CELL_WIDE_SPACER_HEAD()) continue;
                int n = rs.graphemeUtf8();
                if (len + Math.max(n, 1) > out.length) out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, len + n + 16));
                if (n == 0) {
                    out[len++] = ' ';
                } else {
                    MemorySegment.copy(rs.utf8Buffer(), JAVA_BYTE, 0, out, len, n);
                    len += n;
                    keep = len;
                }
            }
            return new String(out, 0, keep, StandardCharsets.UTF_8);
        } finally {
            rs.lock.unlock();
        }
    }

    /** Owned snapshot of the cell at {@code column}. */
    public TerminalCell cell(int column) {
        enter();
        try {
            java.util.Objects.checkIndex(column, rs.columnsUnchecked());
            CellView v = rs.cellView();
            v.bind(gen, index, column);
            return v.toCell();
        } finally {
            rs.lock.unlock();
        }
    }

    /**
     * Visits each cell left to right with a single reused {@link CellView} (no per-cell allocation
     * unless you ask for owned values like {@link CellView#text()}).
     */
    public void forEachCell(CellVisitor visitor) {
        enter();
        try {
            int cols = rs.columnsUnchecked();
            CellView v = rs.cellView();
            for (int x = 0; x < cols; x++) {
                v.bind(gen, index, x);
                visitor.visit(v);
                rs.checkGeneration(gen);
            }
        } finally {
            rs.lock.unlock();
        }
    }

    @Override
    public String toString() {
        return "TerminalRow[" + index + "]";
    }
}
