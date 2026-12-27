package dk.xam.ghostty.tamboui;

import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.toolkit.element.Size;
import dev.tamboui.toolkit.element.StyledElement;
import dev.tamboui.toolkit.event.DragHandler;
import dev.tamboui.toolkit.event.EventResult;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import dk.xam.ghostty.pty.PtySession;
import dk.xam.ghostty.pty.ShellIntegration;
import dk.xam.ghostty.terminal.TerminalSize;
import dk.xam.ghostty.terminal.TerminalStatus;
import dk.xam.ghostty.terminal.SelectionColors;
import dk.xam.ghostty.terminal.SelectionGesture;
import dk.xam.ghostty.terminal.TerminalTheme;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.function.Consumer;

/** A focusable Toolkit element owning a local PTY. Keep it across frames and close it when removed. */
public final class TerminalElement extends StyledElement<TerminalElement> implements AutoCloseable {
    private final Map<String, String> env;
    private final String[] command;
    private PtySession session;
    private int cellWidth, cellHeight;
    private ShellIntegration integration = ShellIntegration.AUTO;
    private TerminalWidget view;
    private TerminalTheme theme;
    private SelectionGesture.Shape selectionShape = SelectionGesture.Shape.LINEAR;
    private SelectionColors selectionColors = SelectionColors.INVERSE;
    private Consumer<TerminalStatus> onStatus;
    private TerminalStatus lastStatus;
    private boolean eof;
    private Runnable onExit;
    private Consumer<TerminalLink> onLink;
    private boolean closed;

    /** Start at the first non-empty layout size. Arguments are literal; env overrides inherited variables. */
    public TerminalElement(Map<String, String> env, String... command) {
        if (command.length == 0) throw new IllegalArgumentException("Missing command");
        this.env = Map.copyOf(env);
        this.command = command.clone();
        focusable();
        // Toolkit 0.7 routes left drags and releases only to a DragHandler.
        onDrag(new DragHandler() {
            @Override public void onDragStart(int x, int y) {
                handleMouseEvent(MouseEvent.press(MouseButton.LEFT, x, y));
            }

            @Override public void onDrag(int x, int y, int dx, int dy) {
                handleMouseEvent(MouseEvent.drag(MouseButton.LEFT, x, y));
            }

            @Override public void onDragEnd(int x, int y) {
                handleMouseEvent(MouseEvent.release(MouseButton.LEFT, x, y));
            }
        });
    }

    @Override public boolean isDraggable() {
        // DragHandler drops modifiers. Keep the original presses for reporting applications.
        return active() && !session.terminal().mouseTracking();
    }

    /** Run once on the UI thread after rendering the last output. By default the final screen stays visible. */
    public TerminalElement onExit(Runnable action) {
        onExit = action;
        return this;
    }

    /** Receive untrusted OSC 8 targets on left press. Enable mouse capture on the Toolkit runner. */
    public TerminalElement onLink(Consumer<TerminalLink> action) {
        onLink = action;
        if (view != null) view.onLink(action);
        return this;
    }

    /** Supply the enclosing terminal's measured pixels per cell, initially or on a scale change. */
    public TerminalElement cellPixels(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Invalid cell dimensions");
        if (closed) throw new IllegalStateException("Terminal closed");
        if (width == cellWidth && height == cellHeight) return this;
        if (session != null) session.resize(new TerminalSize(session.terminal().columns(), session.terminal().rows(), width, height));
        cellWidth = width;
        cellHeight = height;
        return this;
    }

    /** Choose the shape for subsequent local drags. */
    public TerminalElement selectionShape(SelectionGesture.Shape shape) {
        selectionShape = java.util.Objects.requireNonNull(shape);
        if (view != null) view.selectionShape(shape);
        return this;
    }

    /** Selected text and background as 0xRRGGBB; -1 uses the inverse terminal default. */
    public TerminalElement selectionColors(int foreground, int background) {
        selectionColors = new SelectionColors(foreground, background);
        if (view != null) view.selectionColors(foreground, background);
        return this;
    }

    /** Configure shell startup before the first layout. */
    public TerminalElement shellIntegration(ShellIntegration mode) {
        if (session != null || closed) throw new IllegalStateException("Terminal already started or closed");
        integration = java.util.Objects.requireNonNull(mode);
        return this;
    }

    /** Apply colors before launch or update the running terminal's defaults. */
    public TerminalElement theme(TerminalTheme theme) {
        this.theme = theme;
        if (session != null) theme.applyTo(session.terminal());
        return this;
    }

    /** Deliver the latest shell metadata once per changed snapshot on the UI thread. */
    public TerminalElement onStatusChanged(Consumer<TerminalStatus> action) {
        onStatus = action;
        lastStatus = null;
        return this;
    }

    private void start(int cols, int rows) throws IOException {
        session = new PtySession(cols, rows).shellIntegration(integration);
        if (cellWidth > 0) session.resize(new TerminalSize(cols, rows, cellWidth, cellHeight));
        if (theme != null) theme.applyTo(session.terminal());
        view = new TerminalWidget(session.terminal()).onLink(onLink);
        session.start(env, command);
        view.selectionShape(selectionShape).selectionColors(selectionColors.foreground(), selectionColors.background());
    }

    @Override public Size preferredSize(int width, int height, RenderContext context) {
        return Size.UNKNOWN;
    }

    @Override protected void renderContent(Frame frame, Rect area, RenderContext context) {
        if (closed) throw new IllegalStateException("Terminal closed");
        if (area.isEmpty()) return;
        if (session == null) {
            try {
                start(area.width(), area.height());
            } catch (IOException e) {
                try { close(); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
                throw new UncheckedIOException(e);
            }
        } else if (session.terminal().columns() != area.width() || session.terminal().rows() != area.height()) {
            if (cellWidth == 0) session.resize(area.width(), area.height());
            else session.resize(new TerminalSize(area.width(), area.height(), cellWidth, cellHeight));
        }
        if (!eof && session.isFinished()) {
            eof = true;
            view.finishOutput();
        }
        boolean focused = !eof && id() != null && context.isFocused(id());
        if (focused) view.scrollSelection();
        else view.resetMouse();
        frame.renderWidget(view, area);
        if (focused) view.placeCursor(frame);
        var status = session.status();
        if (onStatus != null && !status.equals(lastStatus)) {
            lastStatus = status;
            onStatus.accept(status);
        }
        if (eof && onExit != null) {
            var action = onExit;
            onExit = null;
            action.run();
        }
    }

    private boolean active() {
        return !closed && session != null && !session.isFinished();
    }

    @Override public EventResult handleKeyEvent(KeyEvent event, boolean focused) {
        if (focused && active() && view.handle(event, session::send)) return EventResult.HANDLED;
        return super.handleKeyEvent(event, focused);
    }

    @Override public EventResult handlePasteEvent(PasteEvent event) {
        return active() && view.handle(event, session::send) ? EventResult.HANDLED : EventResult.UNHANDLED;
    }

    @Override public EventResult handleMouseEvent(MouseEvent event) {
        // Without drag capture Toolkit delivers the press but no matching release.
        boolean linkOnly = !active() || (event.isPress() && event.isLeftButton()
                && event.modifiers().shift() && session.terminal().mouseTracking());
        if (!closed && view != null && (linkOnly ? view.handleLink(event) : view.handle(event, session::send))) {
            return EventResult.HANDLED;
        }
        return super.handleMouseEvent(event);
    }

    @Override public void close() throws IOException {
        if (closed) return;
        closed = true;
        try (var child = session) {
            if (view != null) view.close();
        }
    }
}
