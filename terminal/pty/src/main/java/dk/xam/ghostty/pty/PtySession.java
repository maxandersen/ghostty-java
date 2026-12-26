package dk.xam.ghostty.pty;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import dk.xam.ghostty.terminal.TerminalSize;
import dk.xam.ghostty.terminal.TerminalStatus;
import dk.xam.ghostty.vt.GhosttyTerminal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** A local child and its terminal, independent of any view. Configure, start once, close after detaching views. */
public final class PtySession implements AutoCloseable {
    private final GhosttyTerminal terminal;
    private final ArrayBlockingQueue<byte[]> input = new ArrayBlockingQueue<>(1024);
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final CompletableFuture<Void> finished = new CompletableFuture<>();
    private volatile Runnable output = () -> {};
    private volatile Consumer<TerminalStatus> statusChanged = ignored -> {};
    private volatile TerminalStatus status;
    private ShellIntegration integration = ShellIntegration.AUTO;
    private Path resources;
    private PtyProcess process;
    private int widthPx, heightPx;
    private volatile boolean closed;

    /** Enclosing terminal's measured grid on macOS/Linux, empty if stdout supplies no pixel dimensions. */
    public static Optional<TerminalSize> hostSize() { return UnixPty.hostSize(); }

    /** Start with logical 8×16 cells until the view supplies its measured size. */
    public PtySession(int columns, int rows) {
        terminal = GhosttyTerminal.create(columns, rows);
        try {
            resize(columns, rows);
            terminal.effects().onWritePty(this::send);
            TerminalStatus.observe(terminal, update -> {
                status = update;
                statusChanged.accept(update);
            });
        } catch (RuntimeException | Error failure) {
            terminal.close();
            throw failure;
        }
    }

    public GhosttyTerminal terminal() { return terminal; }
    public TerminalStatus status() { return status; }

    /** Called on the reader thread after each chunk. Queue a repaint rather than blocking here. */
    public void onOutput(Runnable listener) { output = Objects.requireNonNull(listener); }

    /** Called inside terminal.write. Queue UI changes; never mutate the terminal here. */
    public void onStatusChanged(Consumer<TerminalStatus> listener) { statusChanged = Objects.requireNonNull(listener); }

    /** Select shell startup behavior before start. Defaults to AUTO. */
    public PtySession shellIntegration(ShellIntegration mode) {
        if (closed || process != null) throw new IllegalStateException("Session already started or closed");
        integration = Objects.requireNonNull(mode);
        return this;
    }

    /** Start a literal argument vector (default: user's shell). Values override inherited environment variables. */
    public void start(Map<String, String> env, String... command) throws IOException {
        if (closed || process != null) throw new IllegalStateException("Session already started or closed");
        var environment = new HashMap<>(System.getenv());
        environment.put("TERM", "xterm-256color");
        environment.remove("COLUMNS");
        environment.remove("LINES");
        environment.putAll(env);
        if (command.length == 0) {
            String shell = environment.get("SHELL");
            if (shell == null || shell.isBlank()) shell = environment.getOrDefault("ComSpec", "/bin/sh");
            command = new String[]{shell};
        }
        int cols = terminal.columns(), rows = terminal.rows();
        try {
            if (integration.applies(command, environment)) {
                resources = Files.createTempDirectory("ghostty-pty-").toAbsolutePath();
                command = integration.prepare(resources, command, environment);
            }
            process = new PtyProcessBuilder(command).setEnvironment(environment).setRedirectErrorStream(true)
                    .setInitialColumns(cols).setInitialRows(rows).start();
        } catch (IOException | RuntimeException error) {
            try { ShellIntegration.cleanup(resources); } catch (IOException cleanup) { error.addSuppressed(cleanup); }
            resources = null;
            throw error;
        }
        resizePty(cols, rows, widthPx, heightPx);
        var in = process.getInputStream();
        var out = process.getOutputStream();
        var writer = workers.submit(() -> {
            try {
                while (true) {
                    out.write(input.take());
                    out.flush();
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException e) {
                if (!closed && process.isAlive()) finished.completeExceptionally(e);
            }
        });
        workers.execute(() -> {
            try {
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    terminal.write(chunk, 0, n);
                    output.run();
                }
                finished.complete(null);
            } catch (Throwable failure) {
                if (closed) finished.complete(null);
                else finished.completeExceptionally(failure);
            } finally {
                writer.cancel(true);
            }
        });
    }

    /** Nonblocking. Transfers ownership of the bytes if accepted. */
    public boolean offer(byte[] bytes) {
        return !closed && !finished.isDone() && (bytes.length == 0 || input.offer(bytes));
    }

    /** Nonblocking input sink. Use offer to handle a full queue explicitly. */
    public void send(byte[] bytes) {
        if (!offer(bytes) && !closed && !finished.isDone()) throw new IllegalStateException("PTY input queue full");
    }

    /** Resize both model and PTY for a cell-based view with no physical pixel metrics. */
    public void resize(int columns, int rows) {
        resize(new TerminalSize(columns, rows, 8, 16));
    }

    /** Resize both model and PTY using measured cell dimensions. */
    public void resize(TerminalSize size) {
        size.applyTo(terminal);
        resizePty(size);
    }

    /** Forward a sizing view's callback without resizing the model twice. */
    public void resizePty(TerminalSize size) {
        resizePty(size.columns(), size.rows(), size.widthPx(), size.heightPx());
    }

    /** Forward the grid and total pixel dimensions from a view that already resized the model. */
    public void resizePty(int columns, int rows, int widthPx, int heightPx) {
        if (columns <= 0 || rows <= 0 || columns > 65535 || rows > 65535 || widthPx < 0 || heightPx < 0)
            throw new IllegalArgumentException("Invalid PTY size");
        this.widthPx = widthPx;
        this.heightPx = heightPx;
        if (!closed && process != null && process.isAlive() && !UnixPty.resize(process, columns, rows, widthPx, heightPx)) {
            process.setWinSize(new WinSize(columns, rows));
        }
    }

    /** The local foreground process group leader, when available. Not the remote command of an SSH session. */
    public Optional<ProcessHandle> foregroundProcess() {
        return process == null || closed || !process.isAlive() ? Optional.empty() : UnixPty.foreground(process);
    }

    /** Completes after EOF or exceptionally on an I/O failure. Dispatch close to the host thread. */
    public CompletionStage<Void> completion() { return finished.minimalCompletionStage(); }

    /** Poll from a UI tick. Propagates worker failures as CompletionException. */
    public boolean isFinished() {
        if (!finished.isDone()) return false;
        finished.join();
        return true;
    }

    /** Stop the child and drain workers before releasing the model. Call from the host, not a worker callback. */
    @Override public void close() throws IOException {
        if (closed) return;
        closed = true;
        workers.shutdownNow();
        try (terminal; workers) {
            if (process != null) {
                try (var in = process.getInputStream(); var out = process.getOutputStream()) {
                    if (process.isAlive()) process.destroyForcibly();
                }
            }
        } finally {
            finished.complete(null);
            ShellIntegration.cleanup(resources);
        }
    }
}
