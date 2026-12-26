package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.GhosttyLibrary;
import dk.xam.ghostty.vt.ffm.generated.GhosttyColorRgb;
import dk.xam.ghostty.vt.ffm.generated.GhosttyGridRef;
import dk.xam.ghostty.vt.ffm.generated.GhosttyPoint;
import dk.xam.ghostty.vt.ffm.generated.GhosttyPointCoordinate;
import dk.xam.ghostty.vt.ffm.generated.GhosttyPointValue;
import dk.xam.ghostty.vt.ffm.generated.GhosttySizeReportSize;
import dk.xam.ghostty.vt.ffm.generated.GhosttyString;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalModeConfig;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalRenderHoldFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttyTerminalSizeFn;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * A libghostty-vt terminal: feed it bytes, read its state, render it via {@link RenderState}.
 *
 * <pre>{@code
 * try (GhosttyTerminal t = GhosttyTerminal.create(80, 24);
 *      RenderState r = t.createRenderState()) {
 *     t.write("Hello \u001b[32mGhostty\u001b[0m!");
 *     r.update();
 *     System.out.println(r.row(0).text());
 * }
 * }</pre>
 *
 * <h2>Threading</h2>
 * All operations are serialized by an internal lock, so a terminal may be handed between
 * threads, but libghostty-vt itself is single-threaded: there is no parallelism inside one
 * terminal. Callbacks ({@link TerminalEffects}) run synchronously on the thread that called
 * {@link #write}; from inside a callback, {@code write}/{@code resize}/{@code reset}/{@code close}
 * throw {@link IllegalStateException} because the native terminal is not reentrant.
 *
 * <h2>Lifetime</h2>
 * {@link #close()} is idempotent. It closes every {@link RenderState} created from this
 * terminal, frees the native terminal, and only then releases callback upcall stubs. Every other
 * method throws {@link IllegalStateException} after close. A {@link Cleaner} frees leaked
 * terminals as a best-effort fallback only.
 */
public final class GhosttyTerminal implements AutoCloseable {

    private static final Cleaner CLEANER = Cleaner.create();
    private static final int MAX_WRITE_CHUNK = 64 * 1024;

    /** Native resources, separate from the facade so the Cleaner can release them. */
    static final class NativeState implements Runnable {
        final Arena arena = Arena.ofShared();
        MemorySegment handle = MemorySegment.NULL;
        MemorySegment search = MemorySegment.NULL;
        volatile boolean released;
        long holdStarted;
        int columns, rows, cellWidth, cellHeight, mouseWidth, mouseHeight;

        boolean reportSize(MemorySegment terminal, MemorySegment userdata, MemorySegment result) {
            // CSI 16 t must agree with SGR 1016, even if the image grid uses device pixels.
            int width = mouseWidth > 0 ? mouseWidth : cellWidth;
            int height = mouseHeight > 0 ? mouseHeight : cellHeight;
            if (width == 0 || height == 0) return false;
            var size = result.reinterpret(GhosttySizeReportSize.sizeof());
            GhosttySizeReportSize.columns(size, (short) columns);
            GhosttySizeReportSize.rows(size, (short) rows);
            GhosttySizeReportSize.cell_width(size, width);
            GhosttySizeReportSize.cell_height(size, height);
            return true;
        }

        // Called synchronously under the terminal lock. Never render or schedule work here.
        void renderHold(MemorySegment terminal, MemorySegment userdata, boolean held) {
            holdStarted = held ? System.nanoTime() : 0;
        }

        @Override
        public void run() { // Cleaner action: only reached if close() was never called
            if (released) return;
            released = true;
            System.getLogger(GhosttyTerminal.class.getName()).log(System.Logger.Level.WARNING,
                    "GhosttyTerminal was not closed; freeing native terminal from Cleaner");
            if (!search.equals(MemorySegment.NULL)) ghostty_search_free(search);
            if (!handle.equals(MemorySegment.NULL)) ghostty_terminal_free(handle);
            arena.close();
        }
    }

    final ReentrantLock lock = new ReentrantLock();
    private final NativeState state;
    private final Cleaner.Cleanable cleanable;
    private final MemorySegment handle;
    private final MemorySegment writeBuf;
    private final MemorySegment scratch; // 64 bytes for small out-params
    private final List<RenderState> renderStates = new ArrayList<>();
    private boolean closed;
    int callbackDepth;
    private GhosttyCallbackException pendingFailure;
    void mouseCellSize(int width, int height) {
        state.mouseWidth = width;
        state.mouseHeight = height;
    }

    private final TerminalEffects effects;
    private final Scrollback scrollback;
    private final Selection selection;
    private final Search search;
    private TerminalInput input;
    private KittyGraphics graphics;

    private GhosttyTerminal(int columns, int rows) {
        GhosttyLibrary.load(); // clear diagnostics before any generated class initializes
        state = new NativeState();
        try {
            MemorySegment out = state.arena.allocate(C_POINTER);
            int r = ghostty_terminal_new(MemorySegment.NULL, out, (short) columns, (short) rows);
            GhosttyException.check(r, "ghostty_terminal_new(" + columns + "x" + rows + ")");
            state.handle = out.get(C_POINTER, 0);
            state.columns = columns;
            state.rows = rows;
            var size = GhosttyTerminalSizeFn.allocate(state::reportSize, state.arena);
            GhosttyException.check(ghostty_terminal_set(state.handle, GHOSTTY_TERMINAL_OPT_SIZE(), size),
                    "ghostty_terminal_set(SIZE)");
            var hold = GhosttyTerminalRenderHoldFn.allocate(state::renderHold, state.arena);
            GhosttyException.check(ghostty_terminal_set(state.handle, GHOSTTY_TERMINAL_OPT_RENDER_HOLD(), hold),
                    "ghostty_terminal_set(RENDER_HOLD)");
            writeBuf = state.arena.allocate(MAX_WRITE_CHUNK);
            scratch = state.arena.allocate(64, 16);
        } catch (RuntimeException | Error e) {
            if (!state.handle.equals(MemorySegment.NULL)) ghostty_terminal_free(state.handle);
            state.released = true;
            state.arena.close();
            throw e;
        }
        handle = state.handle;
        cleanable = CLEANER.register(this, state);
        effects = new TerminalEffects(this);
        scrollback = new Scrollback(this);
        selection = new Selection(this);
        search = new Search(this, state);
    }

    /**
     * Creates a terminal.
     *
     * @param columns 1..65535
     * @param rows    1..65535
     * @throws IllegalArgumentException for invalid dimensions
     * @throws dk.xam.ghostty.vt.ffm.GhosttyNativeException if the native library is missing or incompatible
     * @throws GhosttyException if native creation fails
     */
    public static GhosttyTerminal create(int columns, int rows) {
        checkDimensions(columns, rows);
        return new GhosttyTerminal(columns, rows);
    }

    static void checkDimensions(int columns, int rows) {
        if (columns < 1 || columns > 0xFFFF) throw new IllegalArgumentException("columns must be 1..65535: " + columns);
        if (rows < 1 || rows > 0xFFFF) throw new IllegalArgumentException("rows must be 1..65535: " + rows);
    }

    // ------------------------------------------------------------------ locking helpers

    void enter() {
        lock.lock();
        if (closed) {
            lock.unlock();
            throw new IllegalStateException("terminal is closed");
        }
    }

    int cellWidthPx() { return state.cellWidth; }
    int cellHeightPx() { return state.cellHeight; }

    // Check under the same lock as frame capture. A missing release must not freeze the view.
    boolean renderHeld() {
        return state.holdStarted != 0 && System.nanoTime() - state.holdStarted < 1_000_000_000L;
    }

    // A render snapshot contains the OSC 8 flag but the URI lives on the mutable grid.
    long gridRevision;
    long selectionRevision; // Selection changes damage rows without invalidating OSC 8 targets.
    long capturedRevision;

    long renderRevision() { return gridRevision + selectionRevision; }

    /**
     * Run a short sequence of terminal operations under one lock, excluding concurrent
     * writes, resizes and close. Nested terminal calls are allowed. Do not block, call
     * render-state methods (they take a separate lock), or invoke this from a native
     * callback. Exceptions release the lock but do not roll back earlier operations.
     */
    public <T> T withLock(Supplier<T> action) {
        enterUnlessInCallback("withLock");
        try { return action.get(); }
        finally { exit(); }
    }

    private void enterUnlessInCallback(String op) {
        enter();
        if (callbackDepth > 0) {
            lock.unlock();
            throw new IllegalStateException(op + "() called from inside a terminal callback; libghostty-vt is not reentrant");
        }
    }

    void enterMutating(String op) {
        enterUnlessInCallback(op);
        gridRevision++;
    }

    void exit() {
        lock.unlock();
    }

    MemorySegment handle() {
        return handle;
    }

    Arena arena() {
        return state.arena;
    }

    /** Called by upcall wrappers: record a Java exception instead of letting it reach C. */
    void recordCallbackFailure(String callback, Throwable t) {
        if (pendingFailure == null) pendingFailure = new GhosttyCallbackException(callback, t);
        else pendingFailure.addSuppressed(t);
    }

    /** Must be called while holding the lock, after a native call that can invoke callbacks. */
    void throwPendingCallbackFailure() {
        GhosttyCallbackException f = pendingFailure;
        pendingFailure = null;
        if (f != null) throw f;
    }

    // ------------------------------------------------------------------ writing

    /** Feeds raw bytes (typically PTY output) to the parser. See {@link #write(byte[], int, int)}. */
    public void write(byte[] bytes) {
        write(bytes, 0, bytes.length);
    }

    /**
     * Feeds raw bytes to the VT parser. Arbitrary chunk boundaries are fine: incomplete escape
     * sequences and split UTF-8 are buffered by the native parser until the next write.
     * Synchronous; protocol replies are delivered to {@link TerminalEffects#onWritePty} before
     * this returns.
     *
     * @throws IndexOutOfBoundsException for an invalid range
     * @throws GhosttyCallbackException  if a callback threw (the bytes were still fully processed)
     */
    public void write(byte[] bytes, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        enterMutating("write");
        try {
            int pos = offset, end = offset + length;
            while (pos < end) {
                int n = Math.min(MAX_WRITE_CHUNK, end - pos);
                MemorySegment.copy(bytes, pos, writeBuf, JAVA_BYTE, 0, n);
                ghostty_terminal_vt_write(handle, writeBuf, n);
                pos += n;
            }
            throwPendingCallbackFailure();
        } finally {
            exit();
        }
    }

    /**
     * Feeds the bytes of a segment. Native segments are passed to libghostty-vt directly (no copy);
     * heap segments are copied in chunks.
     */
    public void write(MemorySegment bytes) {
        Objects.requireNonNull(bytes);
        enterMutating("write");
        try {
            if (bytes.isNative()) {
                ghostty_terminal_vt_write(handle, bytes, bytes.byteSize());
            } else {
                long pos = 0, end = bytes.byteSize();
                while (pos < end) {
                    long n = Math.min(MAX_WRITE_CHUNK, end - pos);
                    MemorySegment.copy(bytes, pos, writeBuf, 0, n);
                    ghostty_terminal_vt_write(handle, writeBuf, n);
                    pos += n;
                }
            }
            throwPendingCallbackFailure();
        } finally {
            exit();
        }
    }

    /** Convenience: UTF-8 encodes {@code text} and writes it. The canonical input is bytes. */
    public void write(String text) {
        write(text.getBytes(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------------------------ geometry / state

    /** Resizes the grid, keeping the last cell pixel size (0x0 initially). */
    public void resize(int columns, int rows) {
        resize(columns, rows, state.cellWidth, state.cellHeight);
    }

    /**
     * Resizes the grid ({@code ghostty_terminal_resize}). The primary screen reflows; the cell pixel
     * size is used for image protocols and size reports.
     */
    public void resize(int columns, int rows, int cellWidthPx, int cellHeightPx) {
        checkDimensions(columns, rows);
        if (cellWidthPx < 0 || cellHeightPx < 0) throw new IllegalArgumentException("negative cell size");
        enterMutating("resize");
        try {
            GhosttyException.check(ghostty_terminal_resize(handle, (short) columns, (short) rows, cellWidthPx, cellHeightPx),
                    "ghostty_terminal_resize");
            state.columns = columns;
            state.rows = rows;
            state.cellWidth = cellWidthPx;
            state.cellHeight = cellHeightPx;
            // Do not answer a size query with the previous view's mouse geometry.
            state.mouseWidth = state.mouseHeight = 0;
            throwPendingCallbackFailure();
        } finally {
            exit();
        }
    }

    /** Full terminal reset (RIS), keeping registered callbacks. */
    public void reset() {
        enterMutating("reset");
        try {
            ghostty_terminal_reset(handle);
            throwPendingCallbackFailure();
        } finally {
            exit();
        }
    }

    public int columns() { return getU16(GHOSTTY_TERMINAL_DATA_COLS(), "COLS"); }
    public int rows() { return getU16(GHOSTTY_TERMINAL_DATA_ROWS(), "ROWS"); }
    /** Cursor column in the active area (0-based). */
    public int cursorX() { return getU16(GHOSTTY_TERMINAL_DATA_CURSOR_X(), "CURSOR_X"); }
    /** Cursor row in the active area (0-based). */
    public int cursorY() { return getU16(GHOSTTY_TERMINAL_DATA_CURSOR_Y(), "CURSOR_Y"); }
    public boolean cursorPendingWrap() { return getBool(GHOSTTY_TERMINAL_DATA_CURSOR_PENDING_WRAP(), "CURSOR_PENDING_WRAP"); }
    public boolean cursorVisible() { return getBool(GHOSTTY_TERMINAL_DATA_CURSOR_VISIBLE(), "CURSOR_VISIBLE"); }
    /** Whether any mouse tracking mode is on. */
    public boolean mouseTracking() { return getBool(GHOSTTY_TERMINAL_DATA_MOUSE_TRACKING(), "MOUSE_TRACKING"); }

    public Screen activeScreen() {
        enter();
        try {
            check(ghostty_terminal_get(handle, GHOSTTY_TERMINAL_DATA_ACTIVE_SCREEN(), scratch), "ACTIVE_SCREEN");
            return scratch.get(JAVA_INT, 0) == GHOSTTY_TERMINAL_SCREEN_ALTERNATE() ? Screen.ALTERNATE : Screen.PRIMARY;
        } finally {
            exit();
        }
    }

    /** Window title set via OSC 0/2 ("" if none). Owned copy. */
    public String title() { return getString(GHOSTTY_TERMINAL_DATA_TITLE(), "TITLE"); }

    /** Working directory reported via OSC 7 ("" if none). Owned copy. */
    public String pwd() { return getString(GHOSTTY_TERMINAL_DATA_PWD(), "PWD"); }

    /**
     * Sets the configured default foreground/background ({@code GHOSTTY_TERMINAL_OPT_COLOR_FOREGROUND}/
     * {@code _BACKGROUND}) as packed {@code 0xRRGGBB}; programs may still override them via OSC 10/11.
     * Pass -1 to unset. Note: until <em>both</em> have a value (default or OSC override),
     * {@link RenderState#colors()} reports black for both (upstream render.zig behavior).
     */
    public void setDefaultColors(int foregroundRgb, int backgroundRgb) {
        enterMutating("setDefaultColors");
        try (Arena a = Arena.ofConfined()) {
            setColor(a, GHOSTTY_TERMINAL_OPT_COLOR_FOREGROUND(), foregroundRgb, "COLOR_FOREGROUND");
            setColor(a, GHOSTTY_TERMINAL_OPT_COLOR_BACKGROUND(), backgroundRgb, "COLOR_BACKGROUND");
        } finally {
            exit();
        }
    }

    /** Sets the default cursor color ({@code GHOSTTY_TERMINAL_OPT_COLOR_CURSOR}), -1 to unset. */
    public void setDefaultCursorColor(int rgb) {
        enterMutating("setDefaultCursorColor");
        try (Arena a = Arena.ofConfined()) {
            setColor(a, GHOSTTY_TERMINAL_OPT_COLOR_CURSOR(), rgb, "COLOR_CURSOR");
        } finally {
            exit();
        }
    }

    /** Set all 256 packed RGB defaults. OSC 4 overrides remain under application control. */
    public void setDefaultPalette(int[] palette) {
        if (palette.length != 256) throw new IllegalArgumentException("Expected 256 palette entries");
        enterMutating("setDefaultPalette");
        try (Arena a = Arena.ofConfined()) {
            var colors = GhosttyColorRgb.allocateArray(256, a);
            for (int i = 0; i < 256; i++) {
                int rgb = palette[i];
                if (rgb >>> 24 != 0) throw new IllegalArgumentException("Invalid RGB at " + i);
                putColor(GhosttyColorRgb.asSlice(colors, i), rgb);
            }
            GhosttyException.check(ghostty_terminal_set(handle, GHOSTTY_TERMINAL_OPT_COLOR_PALETTE(), colors),
                    "ghostty_terminal_set(COLOR_PALETTE)");
        } finally {
            exit();
        }
    }

    /** Configure the shape and blink restored by DECSCUSR reset (CSI 0 SP q). */
    public void setDefaultCursor(CursorStyle style, boolean blink) {
        enterMutating("setDefaultCursor");
        try (Arena a = Arena.ofConfined()) {
            GhosttyException.check(ghostty_terminal_set(handle, GHOSTTY_TERMINAL_OPT_DEFAULT_CURSOR_STYLE(),
                    a.allocateFrom(JAVA_INT, style.ordinal())), "ghostty_terminal_set(DEFAULT_CURSOR_STYLE)");
            GhosttyException.check(ghostty_terminal_set(handle, GHOSTTY_TERMINAL_OPT_DEFAULT_CURSOR_BLINK(),
                    a.allocateFrom(JAVA_BYTE, (byte) (blink ? 1 : 0))), "ghostty_terminal_set(DEFAULT_CURSOR_BLINK)");
        } finally {
            exit();
        }
    }

    private static void putColor(MemorySegment v, int rgb) {
        GhosttyColorRgb.r(v, (byte) (rgb >> 16));
        GhosttyColorRgb.g(v, (byte) (rgb >> 8));
        GhosttyColorRgb.b(v, (byte) rgb);
    }

    private void setColor(Arena a, int opt, int rgb, String name) {
        MemorySegment v = MemorySegment.NULL;
        if (rgb >= 0) {
            v = GhosttyColorRgb.allocate(a);
            putColor(v, rgb);
        }
        GhosttyException.check(ghostty_terminal_set(handle, opt, v), "ghostty_terminal_set(" + name + ")");
    }

    /**
     * Set a mode now and on reset. Use before feeding output, for example to enable
     * grapheme clustering by default. Applications can still change the current mode.
     * Ghostty rejects modes that cannot safely be configured as reset defaults.
     */
    public void setDefaultMode(TerminalMode mode, boolean enabled) {
        enterMutating("setDefaultMode");
        try (var a = Arena.ofConfined()) {
            var cfg = GhosttyTerminalModeConfig.allocate(a);
            GhosttyTerminalModeConfig.mode(cfg, mode.packed());
            GhosttyTerminalModeConfig.value(cfg, enabled);
            GhosttyException.check(ghostty_terminal_set(handle, GHOSTTY_TERMINAL_OPT_MODE_DEFAULT(), cfg),
                    "ghostty_terminal_set(MODE_DEFAULT)");
        } finally {
            exit();
        }
    }

    /** Current value of a terminal mode. */
    public boolean mode(TerminalMode mode) {
        enter();
        try {
            MemorySegment cfg = scratch.asSlice(0, GhosttyTerminalModeConfig.sizeof());
            cfg.fill((byte) 0);
            GhosttyTerminalModeConfig.mode(cfg, mode.packed());
            check(ghostty_terminal_get(handle, GHOSTTY_TERMINAL_DATA_MODE(), cfg), "MODE");
            return GhosttyTerminalModeConfig.value(cfg);
        } finally {
            exit();
        }
    }

    /**
     * The OSC 8 hyperlink URI of a viewport cell, if any. Use with
     * {@link CellView#hasHyperlink()} to avoid the lookup for plain cells.
     */
    public Optional<String> hyperlinkAt(int column, int viewportRow) {
        enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment ref = GhosttyGridRef.allocate(a);
            viewportCell(a, column, viewportRow, ref);
            MemorySegment len = a.allocate(JAVA_LONG);
            int r = ghostty_grid_ref_hyperlink_uri(ref, MemorySegment.NULL, 0, len);
            if (r == GHOSTTY_SUCCESS()) return Optional.empty(); // no hyperlink -> written 0
            if (r != GHOSTTY_OUT_OF_SPACE()) check(r, "ghostty_grid_ref_hyperlink_uri");
            long n = len.get(JAVA_LONG, 0);
            MemorySegment buf = a.allocate(n);
            check(ghostty_grid_ref_hyperlink_uri(ref, buf, n, len), "ghostty_grid_ref_hyperlink_uri");
            return Optional.of(new String(buf.asSlice(0, len.get(JAVA_LONG, 0)).toArray(JAVA_BYTE), StandardCharsets.UTF_8));
        } finally {
            exit();
        }
    }

    void viewportCell(Arena a, int column, int row, MemorySegment ref) {
        if (column < 0 || column >= columns() || row < 0 || row >= rows())
            throw new IndexOutOfBoundsException("no cell at " + column + "," + row);
        var point = GhosttyPoint.allocate(a);
        GhosttyPoint.tag(point, GHOSTTY_POINT_TAG_VIEWPORT());
        var coord = GhosttyPointValue.coordinate(GhosttyPoint.value(point));
        GhosttyPointCoordinate.x(coord, (short) column);
        GhosttyPointCoordinate.y(coord, row);
        GhosttyException.check(ghostty_terminal_grid_ref(handle, point, ref), "ghostty_terminal_grid_ref");
    }

    // ------------------------------------------------------------------ accessors

    /** Callbacks for protocol replies and notifications (write_pty, bell, title, ...). */
    public TerminalEffects effects() {
        return effects;
    }

    /** Selection on the active screen, including its scrollback. */
    public Selection selection() { return selection; }

    /** One shared find session, owned by this terminal. */
    public Search search() { return search; }

    /** Viewport scrolling and scrollback queries. */
    public Scrollback scrollback() {
        return scrollback;
    }

    /** Key, mouse, focus and paste encoders configured from this terminal's modes. */
    public TerminalInput input() {
        enter();
        try {
            if (input == null) input = new TerminalInput(this);
            return input;
        } finally {
            exit();
        }
    }

    /** Kitty graphics image storage and animation. */
    public KittyGraphics graphics() {
        enter();
        try {
            if (graphics == null) graphics = new KittyGraphics(this);
            return graphics;
        } finally {
            exit();
        }
    }

    /**
     * Creates a reusable render state for this terminal. Create one per renderer and call
     * {@link RenderState#update()} per frame; don't create one per frame.
     */
    public RenderState createRenderState() {
        enter();
        try {
            RenderState rs = new RenderState(this);
            renderStates.add(rs);
            return rs;
        } finally {
            exit();
        }
    }

    void forget(RenderState rs) {
        lock.lock();
        try {
            renderStates.remove(rs);
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ raw access

    /**
     * Runs {@code action} with the native {@code GhosttyTerminal} handle while holding the terminal
     * lock, so it is serialized with writes and cannot race {@link #close()}. The handle must not
     * escape the action. Use it with the generated bindings
     * ({@code dk.xam.ghostty.vt.ffm.generated.GhosttyVt}). Nothing here makes arbitrary
     * native calls safe: do not free the handle, and do not call {@code ghostty_terminal_set} for
     * options this facade manages ({@code USERDATA}, {@code RENDER_HOLD}, {@code SIZE} and the callbacks in {@link TerminalEffects}).
     */
    public void withNativeHandle(Consumer<MemorySegment> action) {
        enter();
        try {
            gridRevision++;
            action.accept(handle);
        } finally {
            exit();
        }
    }

    /**
     * <b>Unsafe.</b> The raw handle without any locking or lifetime protection. It dangles after
     * {@link #close()}. Prefer {@link #withNativeHandle(Consumer)}.
     */
    public MemorySegment unsafeNativeHandle() {
        enter();
        try {
            return handle;
        } finally {
            exit();
        }
    }

    public boolean isClosed() {
        lock.lock();
        try {
            return closed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Closes render states and encoders created from this terminal, frees the native terminal,
     * then releases callback stubs. Idempotent. Must not be called from a terminal callback.
     */
    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) return;
            if (callbackDepth > 0) throw new IllegalStateException("close() called from inside a terminal callback");
            for (RenderState rs : List.copyOf(renderStates)) rs.close();
            renderStates.clear();
            if (input != null) input.closeNative();
            if (!state.search.equals(MemorySegment.NULL)) ghostty_search_free(state.search);
            closed = true;
            state.released = true;
            ghostty_terminal_free(handle);   // 1. no more callbacks after this
            state.arena.close();             // 2. upcall stubs + scratch
            cleanable.clean();               // no-op: released already set
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ small getters

    static void check(int r, String what) {
        if (r != 0) throw new GhosttyException(what.startsWith("ghostty_") ? what : "ghostty_terminal_get(" + what + ")", r);
    }

    private int getU16(int key, String name) {
        enter();
        try {
            check(ghostty_terminal_get(handle, key, scratch), name);
            return Short.toUnsignedInt(scratch.get(JAVA_SHORT, 0));
        } finally {
            exit();
        }
    }

    private boolean getBool(int key, String name) {
        enter();
        try {
            check(ghostty_terminal_get(handle, key, scratch), name);
            return scratch.get(JAVA_BOOLEAN, 0);
        } finally {
            exit();
        }
    }

    long getU64(int key, String name) {
        enter();
        try {
            check(ghostty_terminal_get(handle, key, scratch), name);
            return scratch.get(JAVA_LONG, 0);
        } finally {
            exit();
        }
    }

    private String getString(int key, String name) {
        enter();
        try {
            MemorySegment s = scratch.asSlice(0, GhosttyString.sizeof());
            check(ghostty_terminal_get(handle, key, s), name);
            return copyString(s);
        } finally {
            exit();
        }
    }

    /** Copies a borrowed {@code GhosttyString} into an owned Java String. */
    static String copyString(MemorySegment ghosttyString) {
        long len = GhosttyString.len(ghosttyString);
        if (len == 0) return "";
        return new String(GhosttyString.ptr(ghosttyString).reinterpret(len).toArray(JAVA_BYTE), StandardCharsets.UTF_8);
    }
}
