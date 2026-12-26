package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyBuffer;
import dk.xam.ghostty.vt.ffm.generated.GhosttyCodepointBuffer;
import dk.xam.ghostty.vt.ffm.generated.GhosttyColorRgb;
import dk.xam.ghostty.vt.ffm.generated.GhosttyRenderStateColors;
import dk.xam.ghostty.vt.ffm.generated.GhosttyRenderStateCursor;
import dk.xam.ghostty.vt.ffm.generated.GhosttyRenderStateOverscan;
import dk.xam.ghostty.vt.ffm.generated.GhosttyRenderStateRowId;
import dk.xam.ghostty.vt.ffm.generated.GhosttyStyle;
import dk.xam.ghostty.vt.ffm.generated.GhosttyStyleColor;
import dk.xam.ghostty.vt.ffm.generated.GhosttyStyleColorValue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * A reusable capture of everything needed to draw one frame, backed by one native
 * {@code GhosttyRenderState} plus one reusable row iterator and one reusable row-cells handle.
 *
 * <p>Per frame: {@link #update()} (the only step that touches the terminal), read
 * {@link #damage()}, draw rows via {@link #forEachRow}, then {@link #clean()}.
 *
 * <h2>Lifetime of views</h2>
 * {@link TerminalRow} and {@link CellView} are borrowed views into native render-state memory.
 * They become stale on the next {@link #update()} or {@link #close()}; using a stale view throws
 * {@link StaleViewException} (checked with a generation counter, not by trusting memory).
 * {@link TerminalCell}, {@link Cursor}, {@link RenderColors} and {@code row.text()} are owned copies.
 *
 * <h2>Threading</h2>
 * Not thread-safe for concurrent readers. {@code update()} locks the terminal; reading after an
 * update does not touch the terminal, so a renderer thread may read while another thread writes
 * to the terminal, as long as nobody calls {@code update()}/{@code close()} on this render state
 * concurrently with readers. An internal lock enforces that for whole-row operations.
 */
public final class RenderState implements AutoCloseable {

    private final GhosttyTerminal terminal;
    final ReentrantLock lock = new ReentrantLock();
    private final Arena arena = Arena.ofShared();
    private final MemorySegment state;
    private final MemorySegment rowIterRef; // GhosttyRenderStateRowIterator* (holds handle)
    private final MemorySegment cellsRef;   // GhosttyRenderStateRowCells* (holds handle)
    private final MemorySegment rowIter;
    private final MemorySegment cells;

    // scratch
    private final MemorySegment u64;   // generic 8-byte out param
    private final MemorySegment style; // GhosttyStyle
    private final MemorySegment rgb;   // GhosttyColorRgb
    private final MemorySegment buf;   // GhosttyBuffer
    private final MemorySegment cpBuf; // GhosttyCodepointBuffer
    private MemorySegment bytes;       // utf8 storage
    private MemorySegment cps;         // codepoint storage

    long generation;
    private long gridRevision, renderRevision;
    private int requestedBelow, nativeBelow, capturedBelow;
    private boolean closed;
    private boolean updated;
    private int cols, rows, cellWidthPx, cellHeightPx;

    // native cursor positions (to avoid re-seeking)
    private int iterRow = -1;   // row the row iterator is positioned on; -1 = repopulate needed
    private int cellsRow = -1;  // row whose cells are loaded into `cells`
    private int cellsCol = -1;  // column `cells` is positioned on
    private final CellView cellView = new CellView(this);

    RenderState(GhosttyTerminal terminal) {
        this.terminal = terminal;
        MemorySegment s = MemorySegment.NULL, it = MemorySegment.NULL, c = MemorySegment.NULL;
        try {
            MemorySegment out = arena.allocate(C_POINTER);
            GhosttyException.check(ghostty_render_state_new(MemorySegment.NULL, out), "ghostty_render_state_new");
            s = out.get(C_POINTER, 0);
            GhosttyException.check(ghostty_render_state_row_iterator_new(MemorySegment.NULL, out), "ghostty_render_state_row_iterator_new");
            it = out.get(C_POINTER, 0);
            GhosttyException.check(ghostty_render_state_row_cells_new(MemorySegment.NULL, out), "ghostty_render_state_row_cells_new");
            c = out.get(C_POINTER, 0);
        } catch (RuntimeException | Error e) {
            ghostty_render_state_row_cells_free(c);
            ghostty_render_state_row_iterator_free(it);
            ghostty_render_state_free(s);
            arena.close();
            throw e;
        }
        state = s;
        rowIter = it;
        cells = c;
        rowIterRef = arena.allocate(C_POINTER);
        rowIterRef.set(C_POINTER, 0, rowIter);
        cellsRef = arena.allocate(C_POINTER);
        cellsRef.set(C_POINTER, 0, cells);
        u64 = arena.allocate(16, 8);
        style = GhosttyStyle.allocate(arena);
        rgb = GhosttyColorRgb.allocate(arena);
        buf = GhosttyBuffer.allocate(arena);
        cpBuf = GhosttyCodepointBuffer.allocate(arena);
        bytes = arena.allocate(64);
        cps = arena.allocate(JAVA_INT, 16);
    }

    /** The terminal this render state reads from. */
    public GhosttyTerminal terminal() {
        return terminal;
    }

    // ------------------------------------------------------------------ update / dirty

    /**
     * Captures the terminal's visible state ({@code ghostty_render_state_update}). Serialized with
     * terminal mutation. Invalidates all previously returned rows and cell views.
     */
    public void update() {
        capture(false);
    }

    /**
     * Capture for presentation unless the application is synchronizing output (DEC 2026).
     * A skipped capture preserves the previous frame, damage and borrowed views. Retry
     * on a later pulse even without new input: a hold expires after one second.
     * Use {@link #update()} for an unconditional capture, e.g. at EOF.
     */
    public boolean updateIfReady() {
        return capture(true);
    }

    private boolean capture(boolean respectHold) {
        lock.lock();
        try {
            checkOpen();
            terminal.enter();
            try {
                if (respectHold && terminal.renderHeld()) return false;
                // If another renderer consumed our dirty rows, toggle one private extra row.
                // Changing overscan forces vt 1.0.1 to rebuild the viewport; DIRTY_FULL only marks it.
                boolean missed = updated && renderRevision != terminal.capturedRevision;
                if (missed || nativeBelow < requestedBelow || nativeBelow > requestedBelow + 1) {
                    int below = nativeBelow == requestedBelow ? requestedBelow + 1 : requestedBelow;
                    GhosttyRenderStateOverscan.above(u64, (short) 0);
                    GhosttyRenderStateOverscan.below(u64, (short) below);
                    check(ghostty_render_state_set(state, GHOSTTY_RENDER_STATE_OPT_OVERSCAN(), u64), "OVERSCAN");
                    nativeBelow = below;
                }
                cellWidthPx = terminal.cellWidthPx();
                cellHeightPx = terminal.cellHeightPx();
                generation++; // invalidate views before native memory changes
                resetCursors();
                GhosttyException.check(ghostty_render_state_update(state, terminal.handle()), "ghostty_render_state_update");
                gridRevision = terminal.gridRevision;
                renderRevision = terminal.capturedRevision = terminal.renderRevision();
            } finally {
                terminal.exit();
            }
            cols = getU16State(GHOSTTY_RENDER_STATE_DATA_COLS(), "COLS");
            rows = getU16State(GHOSTTY_RENDER_STATE_DATA_ROWS(), "ROWS");
            capturedBelow = 0;
            if (requestedBelow > 0) {
                check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_OVERSCAN(), u64), "OVERSCAN");
                capturedBelow = Math.min(requestedBelow, Short.toUnsignedInt(GhosttyRenderStateOverscan.below(u64)));
            }
            updated = true;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Changes since the last {@link #clean()}, from libghostty-vt's dirty tracking
     * ({@code GHOSTTY_RENDER_STATE_DATA_DIRTY} and per-row dirty flags).
     */
    public RenderDamage damage() {
        lock.lock();
        try {
            checkReadable();
            check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_DIRTY(), u64), "DIRTY");
            int d = u64.get(JAVA_INT, 0);
            if (d == GHOSTTY_RENDER_STATE_DIRTY_FALSE()) return RenderDamage.NONE;
            if (d == GHOSTTY_RENDER_STATE_DIRTY_FULL()) return RenderDamage.FULL;
            // PARTIAL: walk the native dirty rows.
            populateRows();
            int[] tmp = new int[rows];
            int n = 0;
            MemorySegment y = u64;
            while (ghostty_render_state_row_iterator_next_dirty(rowIter, y)) {
                int index = Short.toUnsignedInt(y.get(JAVA_SHORT, 0));
                if (index < rows && n < tmp.length) tmp[n++] = index;
            }
            iterRow = Integer.MAX_VALUE; // exhausted; next seek repopulates
            return new RenderDamage.Rows(java.util.Arrays.copyOf(tmp, n));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Marks the captured frame as drawn ({@code ghostty_render_state_clean}): clears the global and
     * per-row dirty flags so the next {@link #update()} reports only new changes.
     */
    public void clean() {
        lock.lock();
        try {
            checkReadable();
            GhosttyException.check(ghostty_render_state_clean(state), "ghostty_render_state_clean");
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ global data

    public int columns() {
        lock.lock();
        try {
            checkReadable();
            return cols;
        } finally {
            lock.unlock();
        }
    }

    /** Width of a cell in placement pixels at capture, or zero if unspecified. */
    public int cellWidthPx() {
        lock.lock();
        try {
            checkReadable();
            return cellWidthPx;
        } finally {
            lock.unlock();
        }
    }

    /** Height of a cell in placement pixels at capture, or zero if unspecified. */
    public int cellHeightPx() {
        lock.lock();
        try {
            checkReadable();
            return cellHeightPx;
        } finally {
            lock.unlock();
        }
    }

    public int rows() {
        lock.lock();
        try {
            checkReadable();
            return rows;
        } finally {
            lock.unlock();
        }
    }

    public Cursor cursor() {
        lock.lock();
        try (Arena a = Arena.ofConfined()) {
            checkReadable();
            MemorySegment c = GhosttyRenderStateCursor.allocate(a);
            GhosttyRenderStateCursor.size(c, GhosttyRenderStateCursor.sizeof());
            check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_CURSOR(), c), "CURSOR");
            boolean in = GhosttyRenderStateCursor.viewport_has_value(c);
            return new Cursor(in,
                    in ? Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_x(c)) : -1,
                    in ? Short.toUnsignedInt(GhosttyRenderStateCursor.viewport_y(c)) : -1,
                    in && GhosttyRenderStateCursor.wide_tail(c),
                    GhosttyRenderStateCursor.visible(c),
                    GhosttyRenderStateCursor.blinking(c),
                    GhosttyRenderStateCursor.password_input(c),
                    CursorStyle.of(GhosttyRenderStateCursor.visual_style(c)));
        } finally {
            lock.unlock();
        }
    }

    public RenderColors colors() {
        lock.lock();
        try (Arena a = Arena.ofConfined()) {
            checkReadable();
            MemorySegment c = GhosttyRenderStateColors.allocate(a);
            GhosttyRenderStateColors.size(c, GhosttyRenderStateColors.sizeof());
            check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_COLORS(), c), "COLORS");
            int[] palette = new int[256];
            MemorySegment p = GhosttyRenderStateColors.palette(c);
            for (int i = 0; i < 256; i++) {
                palette[i] = packRgb(p.asSlice(i * GhosttyColorRgb.sizeof(), GhosttyColorRgb.sizeof()));
            }
            return new RenderColors(packRgb(GhosttyRenderStateColors.background(c)),
                    packRgb(GhosttyRenderStateColors.foreground(c)),
                    GhosttyRenderStateColors.cursor_has_value(c) ? OptionalInt.of(packRgb(GhosttyRenderStateColors.cursor(c))) : OptionalInt.empty(),
                    palette);
        } finally {
            lock.unlock();
        }
    }

    /** Changes whenever the set of image placements changes (0 if Kitty graphics are disabled). */
    public long imagePlacementsGeneration() {
        lock.lock();
        try {
            checkReadable();
            check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_IMAGE_PLACEMENTS_GENERATION(), u64), "IMAGE_PLACEMENTS_GENERATION");
            return u64.get(JAVA_LONG, 0);
        } finally {
            lock.unlock();
        }
    }

    /** Visits the image placements captured by the last update. See {@link KittyGraphics}. */
    public void forEachImage(Consumer<ImagePlacement> visitor) {
        lock.lock();
        try {
            checkReadable();
            ImagePlacement.forEach(this, state, visitor);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Resolve an OSC 8 target only if the live grid still corresponds to this capture.
     * Empty after intervening output or scrolling, even if the label looks identical.
     */
    public java.util.Optional<String> hyperlinkAt(int column, int row) {
        lock.lock();
        try {
            checkReadable();
            terminal.enter();
            try {
                return gridRevision == terminal.gridRevision
                        ? terminal.hyperlinkAt(column, row) : java.util.Optional.empty();
            } finally {
                terminal.exit();
            }
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ rows

    /** Request additional rows below the viewport on the next capture, without scrolling it. */
    public void setOverscanBelow(int count) {
        if (count < 0 || count > 65534) throw new IllegalArgumentException("overscan must be 0..65534");
        lock.lock();
        try {
            checkOpen();
            requestedBelow = count;
        } finally { lock.unlock(); }
    }

    /** Extra rows actually captured. Viewport dimensions, damage and row visitors exclude them. */
    public int overscanBelow() {
        lock.lock();
        try {
            checkReadable();
            return capturedBelow;
        } finally { lock.unlock(); }
    }

    /** Borrow a viewport row or a captured extra row starting at {@link #rows()}. Stale after update/close. */
    public TerminalRow row(int index) {
        lock.lock();
        try {
            checkReadable();
            Objects.checkIndex(index, rows + capturedBelow);
            return new TerminalRow(this, generation, index);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Visits every viewport row top to bottom with one native pass. The {@link TerminalRow} passed
     * is valid inside the visitor (and until the next update) only.
     */
    public void forEachRow(Consumer<TerminalRow> visitor) {
        lock.lock();
        try {
            checkReadable();
            long gen = generation;
            for (int i = 0; i < rows; i++) {
                visitor.accept(new TerminalRow(this, gen, i));
                checkGeneration(gen); // visitor must not update/close
            }
        } finally {
            lock.unlock();
        }
    }

    /** Visits only rows that need redrawing (per {@link #damage()}), cells included. */
    public void forEachDirtyRow(Consumer<TerminalRow> visitor) {
        RenderDamage d = damage();
        lock.lock();
        try {
            long gen = generation;
            switch (d) {
                case RenderDamage.None n -> { }
                case RenderDamage.Full f -> forEachRow(visitor);
                case RenderDamage.Rows r -> {
                    for (int i : r.indices()) {
                        visitor.accept(new TerminalRow(this, gen, i));
                        checkGeneration(gen);
                    }
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** Scoped access to the native {@code GhosttyRenderState}; must not escape, must not be freed. */
    public void withNativeHandle(Consumer<MemorySegment> action) {
        lock.lock();
        try {
            checkOpen();
            action.accept(state);
            resetCursors(); // the action may have moved native iterators
        } finally {
            lock.unlock();
        }
    }

    /** Frees native resources. Idempotent. Views become stale. */
    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) return;
            closed = true;
            generation++;
            ghostty_render_state_row_cells_free(cells);
            ghostty_render_state_row_iterator_free(rowIter);
            ghostty_render_state_free(state);
            arena.close();
        } finally {
            lock.unlock();
        }
        terminal.forget(this);
    }

    public boolean isClosed() {
        lock.lock();
        try {
            return closed;
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ internals used by views

    void checkOpen() {
        if (closed) throw new IllegalStateException("render state is closed");
    }

    private void checkReadable() {
        checkOpen();
        if (!updated) throw new IllegalStateException("call update() before reading the render state");
    }

    void checkGeneration(long gen) {
        if (closed) throw new StaleViewException("render state was closed; view is no longer valid");
        if (gen != generation) throw new StaleViewException("render state was updated; view is stale");
    }

    private void resetCursors() {
        iterRow = -1;
        cellsRow = -1;
        cellsCol = -1;
    }

    private void populateRows() {
        check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR(), rowIterRef), "ROW_ITERATOR");
        iterRow = -1;
        cellsRow = -1;
        cellsCol = -1;
    }

    /** Positions the native row iterator on {@code row}. Forward moves are O(distance). */
    void seekRow(int row) {
        if (iterRow == row) return;
        if (iterRow == -1 || iterRow > row) populateRows();
        while (iterRow < row) {
            if (!ghostty_render_state_row_iterator_next(rowIter)) {
                iterRow = Integer.MAX_VALUE;
                throw new IndexOutOfBoundsException("row " + row);
            }
            iterRow++;
        }
    }

    /** Loads the cells of {@code row} and positions on column {@code col}. */
    void seekCell(int row, int col) {
        if (cellsRow != row) {
            seekRow(row);
            check(ghostty_render_state_row_get(rowIter, GHOSTTY_RENDER_STATE_ROW_DATA_CELLS(), cellsRef), "ROW_DATA_CELLS");
            cellsRow = row;
            cellsCol = -1;
        }
        if (cellsCol == col) return;
        if (col == cellsCol + 1) {
            if (!ghostty_render_state_row_cells_next(cells)) throw new IndexOutOfBoundsException("column " + col);
        } else {
            int r = ghostty_render_state_row_cells_select(cells, (short) col);
            if (r == GHOSTTY_INVALID_VALUE()) throw new IndexOutOfBoundsException("column " + col);
            check(r, "ghostty_render_state_row_cells_select");
        }
        cellsCol = col;
    }

    boolean rowBool(int row, int key, String name) {
        seekRow(row);
        check(ghostty_render_state_row_get(rowIter, key, u64), name);
        return u64.get(JAVA_BOOLEAN, 0);
    }

    long rowRaw(int row) {
        seekRow(row);
        check(ghostty_render_state_row_get(rowIter, GHOSTTY_RENDER_STATE_ROW_DATA_RAW(), u64), "ROW_DATA_RAW");
        return u64.get(JAVA_LONG, 0);
    }

    RowId rowId(int row) {
        seekRow(row);
        MemorySegment id = u64; // 16 bytes
        check(ghostty_render_state_row_get(rowIter, GHOSTTY_RENDER_STATE_ROW_DATA_ID(), id), "ROW_DATA_ID");
        return new RowId(id.get(JAVA_LONG, 0), id.get(JAVA_LONG, 8));
    }

    int columnsUnchecked() {
        return cols;
    }

    // --- per-cell reads; caller has called seekCell ---

    long cellRaw() {
        check(ghostty_render_state_row_cells_get(cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_RAW(), u64), "CELLS_DATA_RAW");
        return u64.get(JAVA_LONG, 0);
    }

    int cellRawInt(long raw, int key, String name) {
        u64.set(JAVA_LONG, 0, 0);
        int r = ghostty_cell_get(raw, key, u64);
        if (r != 0) throw new GhosttyException("ghostty_cell_get(" + name + ")", r);
        return u64.get(JAVA_INT, 0);
    }

    boolean cellRawBool(long raw, int key, String name) {
        u64.set(JAVA_LONG, 0, 0);
        int r = ghostty_cell_get(raw, key, u64);
        if (r != 0) throw new GhosttyException("ghostty_cell_get(" + name + ")", r);
        return u64.get(JAVA_BOOLEAN, 0);
    }

    boolean cellBool(int key, String name) {
        check(ghostty_render_state_row_cells_get(cells, key, u64), name);
        return u64.get(JAVA_BOOLEAN, 0);
    }

    int graphemeCount() {
        check(ghostty_render_state_row_cells_get(cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_LEN(), u64), "GRAPHEMES_LEN");
        return u64.get(JAVA_INT, 0);
    }

    /** Resolved fg/bg as 0xRRGGBB or -1 when the cell uses the default. */
    int cellColor(int key, String name) {
        int r = ghostty_render_state_row_cells_get(cells, key, rgb);
        if (r == GHOSTTY_NO_VALUE()) return -1;
        check(r, name);
        return packRgb(rgb);
    }

    /** UTF-8 bytes of the grapheme into the internal buffer; returns length. */
    int graphemeUtf8() {
        while (true) {
            GhosttyBuffer.ptr(buf, bytes);
            GhosttyBuffer.cap(buf, bytes.byteSize());
            GhosttyBuffer.len(buf, 0);
            int r = ghostty_render_state_row_cells_get(cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_UTF8(), buf);
            if (r == GHOSTTY_OUT_OF_SPACE()) {
                bytes = arena.allocate(Math.max(GhosttyBuffer.len(buf), bytes.byteSize() * 2));
                continue;
            }
            check(r, "GRAPHEMES_UTF8");
            return (int) GhosttyBuffer.len(buf);
        }
    }

    MemorySegment utf8Buffer() {
        return bytes;
    }

    private static final String[] ASCII = new String[128];
    static {
        for (int i = 0; i < ASCII.length; i++) ASCII[i] = Character.toString(i);
    }

    String graphemeString() {
        int n = graphemeUtf8();
        if (n == 0) return "";
        if (n == 1) return ASCII[Byte.toUnsignedInt(bytes.get(JAVA_BYTE, 0))];
        return new String(bytes.asSlice(0, n).toArray(JAVA_BYTE), StandardCharsets.UTF_8);
    }

    int[] graphemeCodePoints() {
        while (true) {
            GhosttyCodepointBuffer.ptr(cpBuf, cps);
            GhosttyCodepointBuffer.cap(cpBuf, cps.byteSize() / 4);
            GhosttyCodepointBuffer.len(cpBuf, 0);
            int r = ghostty_render_state_row_cells_get(cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_BUF(), cpBuf);
            if (r == GHOSTTY_OUT_OF_SPACE()) {
                cps = arena.allocate(JAVA_INT, Math.max(GhosttyCodepointBuffer.len(cpBuf), cps.byteSize() / 2));
                continue;
            }
            check(r, "GRAPHEMES_BUF");
            return cps.asSlice(0, GhosttyCodepointBuffer.len(cpBuf) * 4).toArray(JAVA_INT);
        }
    }

    short cellStyleFlags() {
        check(ghostty_render_state_row_cells_get(cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_STYLE(), style), "CELLS_DATA_STYLE");
        return GhosttyStyle.flags(style);
    }

    CellStyle cellStyle() {
        int flags = Short.toUnsignedInt(cellStyleFlags());
        return new CellStyle(color(GhosttyStyle.fg_color(style)), color(GhosttyStyle.bg_color(style)),
                color(GhosttyStyle.underline_color(style)), flags);
    }

    CellView cellView() {
        return cellView;
    }

    private static TerminalColor color(MemorySegment styleColor) {
        int tag = Byte.toUnsignedInt(GhosttyStyleColor.tag(styleColor));
        MemorySegment v = GhosttyStyleColor.value(styleColor);
        if (tag == GHOSTTY_STYLE_COLOR_PALETTE()) return new TerminalColor.Palette(Byte.toUnsignedInt(GhosttyStyleColorValue.palette(v)));
        if (tag == GHOSTTY_STYLE_COLOR_RGB()) return TerminalColor.Rgb.ofPacked(packRgb(GhosttyStyleColorValue.rgb(v)));
        return TerminalColor.DEFAULT;
    }

    static int packRgb(MemorySegment rgb) {
        return (Byte.toUnsignedInt(GhosttyColorRgb.r(rgb)) << 16) | (Byte.toUnsignedInt(GhosttyColorRgb.g(rgb)) << 8)
                | Byte.toUnsignedInt(GhosttyColorRgb.b(rgb));
    }

    private int getU16State(int key, String name) {
        check(ghostty_render_state_get(state, key, u64), name);
        return Short.toUnsignedInt(u64.get(JAVA_SHORT, 0));
    }

    /** Hot path: builds the message only on failure. {@code what} must be a constant. */
    private static void check(int r, String what) {
        if (r != 0) throw new GhosttyException(what.startsWith("ghostty_") ? what : "render state " + what, r);
    }

    static {
        // RowId scratch reuse relies on this.
        assert GhosttyRenderStateRowId.sizeof() == 16;
    }
}
