package dk.xam.ghostty.tamboui;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.toolkit.element.Size;
import dev.tamboui.toolkit.element.StyledElement;
import dev.tamboui.toolkit.event.EventResult;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import dk.xam.ghostty.vt.GhosttyTerminal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** A focusable Toolkit element owning a local PTY. Keep it across frames and close it when removed. */
public final class TerminalElement extends StyledElement<TerminalElement> implements AutoCloseable {
    private final PtyProcessBuilder builder;
    private final ArrayBlockingQueue<byte[]> input = new ArrayBlockingQueue<>(256);
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private GhosttyTerminal terminal;
    private TerminalWidget view;
    private PtyProcess process;
    private Future<?> reader, writer;
    private Runnable onExit;
    private Consumer<TerminalLink> onLink;
    private boolean closed;

    /** Start at the first non-empty layout size. Arguments are literal; env overrides inherited variables. */
    public TerminalElement(Map<String, String> env, String... command) {
        if (command.length == 0) throw new IllegalArgumentException("Missing command");
        var environment = new HashMap<>(System.getenv());
        environment.put("TERM", "xterm-256color");
        environment.remove("COLUMNS");
        environment.remove("LINES");
        environment.putAll(env);
        builder = new PtyProcessBuilder(command.clone()).setEnvironment(environment).setRedirectErrorStream(true);
        focusable();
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

    private void start(int cols, int rows) throws IOException {
        terminal = GhosttyTerminal.create(cols, rows);
        view = new TerminalWidget(terminal).onLink(onLink);
        terminal.effects().onWritePty(input::add);
        process = builder.setInitialColumns(cols).setInitialRows(rows).start();
        var in = process.getInputStream();
        var out = process.getOutputStream();
        reader = workers.submit(() -> {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) terminal.write(chunk, 0, n);
            return null;
        });
        writer = workers.submit(() -> {
            while (true) {
                out.write(input.take());
                out.flush();
            }
        });
    }

    @Override public Size preferredSize(int width, int height, RenderContext context) {
        return Size.UNKNOWN;
    }

    @Override protected void renderContent(Frame frame, Rect area, RenderContext context) {
        if (closed) throw new IllegalStateException("Terminal closed");
        if (area.isEmpty()) return;
        if (process == null) {
            try {
                start(area.width(), area.height());
            } catch (IOException e) {
                try { close(); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
                throw new UncheckedIOException(e);
            }
        } else if (terminal.columns() != area.width() || terminal.rows() != area.height()) {
            terminal.resize(area.width(), area.height());
            if (process.isAlive()) process.setWinSize(new WinSize(area.width(), area.height()));
        }
        if (reader.state() == Future.State.FAILED) throw new IllegalStateException("PTY read failed", reader.exceptionNow());
        if (writer.state() == Future.State.FAILED) throw new IllegalStateException("PTY write failed", writer.exceptionNow());
        boolean eof = reader.isDone();
        if (eof && !writer.isCancelled()) {
            writer.cancel(true);
            view.finishOutput();
        }
        frame.renderWidget(view, area);
        if (!eof && id() != null && context.isFocused(id())) view.placeCursor(frame);
        if (eof && onExit != null) {
            var action = onExit;
            onExit = null;
            action.run();
        }
    }

    private boolean active() {
        return !closed && reader != null && !reader.isDone();
    }

    @Override public EventResult handleKeyEvent(KeyEvent event, boolean focused) {
        if (focused && active() && view.handle(event, input::add)) return EventResult.HANDLED;
        return super.handleKeyEvent(event, focused);
    }

    @Override public EventResult handlePasteEvent(PasteEvent event) {
        return active() && view.handle(event, input::add) ? EventResult.HANDLED : EventResult.UNHANDLED;
    }

    @Override public EventResult handleMouseEvent(MouseEvent event) {
        if (!closed && view != null && (active() ? view.handle(event, input::add) : view.handleLink(event))) {
            return EventResult.HANDLED;
        }
        return super.handleMouseEvent(event);
    }

    @Override public void close() throws IOException {
        if (closed) return;
        closed = true;
        if (writer != null) writer.cancel(true);
        try (var model = terminal; var widget = view; workers) {
            if (process != null) {
                try (var in = process.getInputStream(); var out = process.getOutputStream()) {
                    if (process.isAlive()) process.destroyForcibly();
                }
            }
        }
    }
}
