package dk.xam.ghostty.tamboui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.tui.event.Event;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import dev.tamboui.tui.event.PasteEvent;
import dev.tamboui.widget.Widget;
import dk.xam.ghostty.terminal.SelectionGesture;
import dk.xam.ghostty.terminal.LinkIndex;
import dk.xam.ghostty.vt.CellStyle;
import dk.xam.ghostty.vt.CellView;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.Cursor;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderColors;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.TerminalInput;
import dk.xam.ghostty.vt.Underline;

import java.io.IOException;
import java.util.BitSet;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A fixed-grid view of a caller-owned terminal. Reuse one widget across frames and close it
 * when detached. Render and close on the UI thread; terminal writes may run elsewhere.
 * The host owns focus, transport and terminal resizing. Route focused events to
 * {@link #handle(Event, Consumer)} and use {@link #placeCursor(Frame)} after drawing.
 */
public final class TerminalWidget implements Widget, AutoCloseable {
    private final RenderState state;
    private final SelectionGesture selection;
    private int clickX, clickY, clicks;
    private long lastPress, lastScroll;
    private boolean scrolling;
    private Cursor cursor;
    private Rect area = Rect.ZERO;
    private Rect clip = Rect.ZERO;
    private final LinkIndex links;
    private LinkIndex.Press pressedLink;
    private KeyModifiers pressModifiers = KeyModifiers.NONE;
    private final BitSet underlined = new BitSet();
    private boolean revealLinks;

    /** Attaches a view without taking ownership of the terminal. */
    public TerminalWidget(GhosttyTerminal terminal) {
        state = terminal.createRenderState();
        links = new LinkIndex(state, (x, y) -> clip.contains(area.x() + x, area.y() + y));
        selection = new SelectionGesture(terminal);
    }

    /** The last captured cursor in terminal coordinates, or null before the first capture. */
    public Cursor cursor() {
        return cursor;
    }

    /** Show the child cursor on a focused frame, accounting for borders and clipping. */
    public void placeCursor(Frame frame) {
        if (cursor == null || !cursor.visible() || !cursor.inViewport()) return;
        int x = area.x() + cursor.x(), y = area.y() + cursor.y();
        if (clip.contains(x, y)) frame.setCursorPosition(x, y);
    }

    /** Register matchers or inspect visible hits in viewport coordinates after rendering. */
    public LinkIndex links() { return links; }

    /** Underline matches on subsequent renders. The host chooses how to toggle this mode. */
    public TerminalWidget revealLinks(boolean reveal) {
        revealLinks = reveal;
        return this;
    }

    /** Underline OSC 8 links and deliver untrusted targets on local clicks. */
    public TerminalWidget onLink(Consumer<TerminalLink> action) {
        links.setOnLink(action == null ? null : link -> action.accept(new TerminalLink(link, pressModifiers)));
        return this;
    }

    /** As onLink, using shared viewport bounds and TerminalInput modifier masks instead. */
    public TerminalWidget onTerminalLink(Consumer<dk.xam.ghostty.terminal.TerminalLink> action) {
        links.setOnLink(action);
        return this;
    }

    private LinkIndex.Press pressLink(MouseEvent mouse) {
        var m = mouse.modifiers();
        pressModifiers = m;
        int mods = (m.shift() ? TerminalInput.SHIFT : 0) | (m.ctrl() ? TerminalInput.CTRL : 0)
                | (m.alt() || m.meta() ? TerminalInput.ALT : 0) | (m.superKey() ? TerminalInput.SUPER : 0);
        return links.press(mouse.x() - area.x(), mouse.y() - area.y(), mods);
    }

    // Toolkit's non-draggable elements receive only the press.
    boolean handleLink(MouseEvent mouse) {
        if (cursor == null || !mouse.isPress() || !mouse.isLeftButton()) return false;
        var press = pressLink(mouse);
        return press != null && press.release(mouse.x() - area.x(), mouse.y() - area.y());
    }

    /** Route focused input, declining unsafe pastes. The sink should queue bytes without blocking. */
    public boolean handle(Event event, Consumer<byte[]> send) {
        return handle(event, send, text -> false);
    }

    /**
     * Encode focused input using current terminal modes. Returns true for handled events,
     * including local scrollback and declined pastes. Offer host shortcuts first.
     */
    public boolean handle(Event event, Consumer<byte[]> send, Predicate<String> confirmUnsafePaste) {
        if (state.isClosed()) throw new IllegalStateException("TerminalWidget is closed");
        var terminal = state.terminal();
        if (event instanceof MouseEvent mouse && cursor != null && select(mouse)) return true;
        byte[] bytes = switch (event) {
            case KeyEvent key -> TerminalEvents.key(terminal.input(), key);
            case PasteEvent paste -> terminal.input().encodePaste(paste.text(), confirmUnsafePaste);
            case MouseEvent mouse when cursor != null && clip.contains(mouse.x(), mouse.y()) ->
                    TerminalEvents.mouse(state, mouse, mouse.x() - area.x(), mouse.y() - area.y());
            default -> null;
        };
        if (bytes == null) return false;
        if (bytes.length > 0) {
            if (!(event instanceof MouseEvent) && !terminal.scrollback().viewportAtBottom()) {
                terminal.scrollback().scrollToBottom();
            }
            send.accept(bytes);
        }
        return true;
    }

    private boolean select(MouseEvent mouse) {
        int x = mouse.x() - area.x(), y = mouse.y() - area.y();
        if (mouse.isPress() && mouse.isLeftButton()) {
            selection.reset();
            pressedLink = null;
            scrolling = false;
            if (!clip.contains(mouse.x(), mouse.y()) || x >= state.columns() || y >= state.rows()
                    || (state.terminal().mouseTracking() && !mouse.modifiers().shift())) {
                clicks = 0;
                return false;
            }
            // TamboUI reports individual presses, not the desktop toolkits' click count.
            long now = System.nanoTime();
            clicks = clicks < 3 && x == clickX && y == clickY && now - lastPress < 500_000_000L ? clicks + 1 : 1;
            if (clicks == 1) pressedLink = pressLink(mouse);
            clickX = x;
            clickY = y;
            lastPress = now;
            selection.press(x, y, clicks);
        } else if (selection.active() && mouse.isLeftButton() && mouse.kind() == MouseEventKind.DRAG) {
            pressedLink = null;
            clicks = 0;
            boolean outside = selection.drag(x, y);
            if (outside && !scrolling) lastScroll = System.nanoTime();
            scrolling = outside;
        } else if (selection.active() && mouse.isRelease() && mouse.isLeftButton()) {
            selection.release();
            scrolling = false;
            var press = pressedLink;
            pressedLink = null;
            if (press != null) press.release(x, y);
        } else return false;
        return true;
    }

    /** Call on UI ticks while focused. Redraw if a drag past the viewport scrolled history. */
    public boolean scrollSelection() {
        if (!scrolling || System.nanoTime() - lastScroll < 60_000_000L) return false;
        lastScroll = System.nanoTime();
        scrolling = selection.scroll();
        return scrolling;
    }

    /** Cancel a drag on focus loss without clearing selected text. */
    public void resetMouse() {
        pressedLink = null;
        clicks = 0;
        scrolling = false;
        selection.reset();
    }

    /** Draw the last captured Kitty placements after TamboUI has written the text frame. */
    public void presentImages(KittyOverlay overlay) throws IOException {
        if (cursor == null || clip.isEmpty()) overlay.clear();
        else overlay.present(state, area, clip);
    }

    /** Capture even an unterminated synchronized frame at EOF, then render as usual. */
    public void finishOutput() {
        state.update();
        links.invalidate();
        cursor = state.cursor();
    }

    /** Draw the viewport at the area's origin, clipping rather than reflowing its contents. */
    @Override public void render(Rect area, Buffer buffer) {
        links.invalidate();
        this.area = area;
        clip = area.intersection(buffer.area());
        if (clip.isEmpty()) return;
        if (state.updateIfReady()) cursor = state.cursor();
        buffer.clear(clip);
        if (cursor == null) return; // First frame is still inside a synchronized update.

        underlined.clear();
        int cols = state.columns();
        if (revealLinks) {
            for (var hit : links.visible()) {
                underlined.set(hit.startRow() * cols + hit.startColumn(), hit.endRow() * cols + hit.endColumn() + 1);
            }
        }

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
                // Never pass a child's virtual placement IDs through to the host terminal.
                if (clipped || !cell.hasText() || cell.codePoint() == 0x10eeee) {
                    buffer.set(x, y, style == defaults ? blank : new Cell(" ", style));
                } else {
                    if ((links.hasHyperlinkHandler() && cell.hasHyperlink())
                            || underlined.get(cell.row() * cols + cell.column())) style = style.underlined();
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
        resetMouse();
        links.close();
        state.close();
    }
}
