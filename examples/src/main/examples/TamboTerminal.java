//JAVA 25+
//SOURCES ../../../../terminal/javafx/src/main/java/dk/xam/ghostty/javafx/KittyPng.java
//DEPS dk.xam.ghostty:ghostty-tamboui:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//DEPS dev.tamboui:tamboui-toolkit:0.7.0
//DEPS dev.tamboui:tamboui-jline3-backend:0.7.0
//DEPS org.jetbrains.pty4j:pty4j:0.13.12
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Margin;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.terminal.Backend;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import dev.tamboui.tui.event.ResizeEvent;
import dk.xam.ghostty.javafx.KittyPng;
import dk.xam.ghostty.tamboui.KittyOverlay;
import dk.xam.ghostty.tamboui.TerminalWidget;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalMode;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static dev.tamboui.toolkit.Toolkit.panel;
import static dev.tamboui.toolkit.Toolkit.widget;

/** Live PTY panes inside TamboUI. Ctrl+B then v/s splits; Ctrl+] closes the focused pane. */
public class TamboTerminal {
    private final ArrayList<Pane> panes = new ArrayList<>();
    private final AtomicBoolean repaint = new AtomicBoolean(true);
    private Backend kitty;
    private Layout root;
    private Pane active;
    private int nextId = 1;
    private boolean prefix, zoom;
    private PasteEvent pendingPaste;
    private String notice = "";

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && (args[0].equals("-") || args[0].equals("--sample"))) {
            playback(args[0].equals("-"));
            return;
        }
        var config = TuiConfig.builder().mouseCapture(true).bracketedPaste(true).noTick().build();
        try (var tui = TuiRunner.create(config)) {
            new TamboTerminal().run(tui, args);
        }
    }

    private void run(TuiRunner tui, String[] args) throws Exception {
        boolean forceKitty = args.length > 0 && args[0].equals("--kitty");
        if (forceKitty) args = java.util.Arrays.copyOfRange(args, 1, args.length);
        String term = System.getenv("TERM"), program = System.getenv("TERM_PROGRAM");
        if (forceKitty || "xterm-kitty".equals(term) || "xterm-ghostty".equals(term) || "xterm-rex".equals(term)
                || "ghostty".equalsIgnoreCase(program) || "rex".equalsIgnoreCase(program)) {
            KittyPng.install();
            kitty = tui.backend();
        }
        var size = tui.backend().size();
        active = new Pane(Rect.of(size.width(), size.height()), args);
        root = active;
        panes.add(active);
        try {
            while (tui.isRunning()) {
                for (int i = panes.size() - 1; i >= 0; i--) {
                    Pane pane = panes.get(i);
                    if (pane.finished()) remove(pane);
                }
                if (panes.isEmpty()) break;
                if (repaint.getAndSet(false) || panes.stream().anyMatch(p -> p.terminal.mode(TerminalMode.SYNCHRONIZED_OUTPUT))) {
                    tui.draw(this::draw);
                    if (kitty != null) {
                        for (Pane pane : panes) {
                            if (pane.bounds.inner(Margin.uniform(1)).isEmpty()) pane.images.clear();
                            else pane.view.presentImages(pane.images);
                        }
                        kitty.flush();
                    }
                }
                var event = tui.pollEvent(Duration.ofMillis(20));
                if (event == null) continue;
                if (event instanceof ResizeEvent) {
                    repaint.set(true);
                } else if (pendingPaste != null) {
                    if (event instanceof KeyEvent key && key.isPress()) {
                        if (key.isCharIgnoreCase('y') && !key.hasNonShiftModifier()) {
                            active.view.handle(pendingPaste, active::send, text -> true);
                        }
                        pendingPaste = null;
                        repaint.set(true);
                    } else if (event instanceof MouseEvent mouse && mouse.isPress()) {
                        pendingPaste = null;
                        repaint.set(true);
                    }
                } else if (event instanceof PasteEvent paste) {
                    prefix = false;
                    active.view.handle(paste, active::send, text -> {
                        pendingPaste = paste;
                        return false; // Confirm on the UI thread before sending anything.
                    });
                    repaint.set(true);
                } else if (event instanceof KeyEvent key && shortcut(key)) {
                    repaint.set(true);
                } else if (event instanceof MouseEvent mouse) {
                    for (Pane pane : panes) {
                        if (!pane.bounds.contains(mouse.x(), mouse.y())) continue;
                        if (mouse.isPress()) focus(pane);
                        if (pane.view.handle(mouse, pane::send)) repaint.set(true);
                        break;
                    }
                } else if (active.view.handle(event, active::send)) {
                    repaint.set(true);
                }
            }
        } finally {
            panes.forEach(Pane::close);
        }
    }

    private void draw(Frame frame) {
        root.place(frame.area());
        // Keep all sessions alive when the window is too small to show their borders.
        if (zoom || panes.stream().anyMatch(p -> p.bounds.width() < 3 || p.bounds.height() < 3)) {
            panes.forEach(p -> p.place(Rect.ZERO));
            active.place(frame.area());
        }
        for (Pane pane : panes) pane.draw(frame);
    }

    private boolean shortcut(KeyEvent key) {
        if (!key.isPress()) return prefix;
        boolean ctrlB = key.hasCtrl() && key.isChar('b');
        notice = "";
        if (key.hasCtrl() && key.isChar(']')) {
            remove(active);
        } else if (!prefix) {
            prefix = ctrlB;
            return ctrlB;
        } else {
            prefix = false;
            if (ctrlB) return false; // Ctrl+B twice sends one Ctrl+B to the child.
            if (key.isChar('v') || key.isChar('%')) split(true);
            else if (key.isChar('s') || key.isChar('"')) split(false);
            else if (key.isChar('o')) focus(panes.get((panes.indexOf(active) + 1) % panes.size()));
            else if (key.isChar('z') && panes.size() > 1) zoom = !zoom;
            else if (key.isChar('x')) remove(active);
        }
        return true;
    }

    private void split(boolean sideBySide) {
        Rect area = active.bounds;
        if (zoom || panes.stream().anyMatch(p -> p.bounds.isEmpty())) {
            notice = "Restore layout first";
            return;
        }
        if (area.width() < (sideBySide ? 24 : 12) || area.height() < (sideBySide ? 4 : 8)) {
            notice = "Too small to split";
            return;
        }
        try {
            // Always start a shell, never replay a command supplied for the first pane.
            Pane next = new Pane(half(area, sideBySide, true), new String[0]);
            root = root.replace(active, new Split(active, next, sideBySide));
            panes.add(panes.indexOf(active) + 1, next);
            focus(next);
        } catch (IOException e) {
            notice = "Shell launch failed";
        }
    }

    private void focus(Pane pane) {
        if (pane == active) return;
        if (active != null) active.focus(false);
        pendingPaste = null; // Never send a pending paste to a different shell.
        active = pane;
        active.focus(true);
        prefix = false;
        repaint.set(true);
    }

    private void remove(Pane pane) {
        int index = panes.indexOf(pane);
        panes.remove(index);
        root = root.replace(pane, null);
        if (active == pane) {
            active = null;
            if (!panes.isEmpty()) focus(panes.get(Math.min(index, panes.size() - 1)));
        }
        if (panes.size() <= 1) zoom = false;
        pane.close();
        repaint.set(true);
    }

    interface Layout {
        void place(Rect area);

        default Layout replace(Layout target, Layout replacement) {
            return this == target ? replacement : this;
        }
    }

    record Split(Layout first, Layout second, boolean sideBySide) implements Layout {
        @Override public void place(Rect area) {
            first.place(half(area, sideBySide, false));
            second.place(half(area, sideBySide, true));
        }

        @Override public Layout replace(Layout target, Layout replacement) {
            Layout a = first.replace(target, replacement);
            Layout b = second.replace(target, replacement);
            if (a == null) return b;
            if (b == null) return a;
            return new Split(a, b, sideBySide);
        }
    }

    private static Rect half(Rect area, boolean sideBySide, boolean second) {
        int cut = (sideBySide ? area.width() : area.height()) / 2;
        if (sideBySide) return new Rect(area.x() + (second ? cut : 0), area.y(),
                second ? area.width() - cut : cut, area.height());
        return new Rect(area.x(), area.y() + (second ? cut : 0), area.width(),
                second ? area.height() - cut : cut);
    }

    private static final int CELL_WIDTH = 8, CELL_HEIGHT = 16;

    // Pty4J drops ws_xpixel/ws_ypixel. icat reads them from the PTY, not via a VT query.
    private static boolean setPixelSize(PtyProcess process, int cols, int rows) {
        if (!(process instanceof com.pty4j.unix.UnixPtyProcess unix)) return false;
        long request = switch (System.getProperty("os.name")) {
            case "Mac OS X" -> 0x80087467L;
            case "Linux" -> 0x5414L;
            default -> 0;
        };
        if (request == 0) return false;
        try (var arena = Arena.ofConfined()) {
            var linker = Linker.nativeLinker();
            var ioctl = linker.downcallHandle(linker.defaultLookup().findOrThrow("ioctl"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                            ValueLayout.JAVA_LONG, ValueLayout.ADDRESS), Linker.Option.firstVariadicArg(2));
            var size = arena.allocateFrom(ValueLayout.JAVA_SHORT, (short) rows, (short) cols,
                    (short) Math.min(65535, cols * CELL_WIDTH), (short) Math.min(65535, rows * CELL_HEIGHT));
            return (int) ioctl.invokeExact(unix.getPty().getMasterFD(), request, size) == 0;
        } catch (Throwable failure) {
            if (failure instanceof Error error) throw error;
            return false;
        }
    }

    private final class Pane implements Layout, AutoCloseable {
        final int id = nextId++;
        final GhosttyTerminal terminal;
        final TerminalWidget view;
        final KittyOverlay images = kitty == null ? null : new KittyOverlay(kitty);
        final PtyProcess pty;
        final ArrayBlockingQueue<byte[]> input = new ArrayBlockingQueue<>(1024);
        final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        final Future<?> reader, writer;
        Rect bounds;

        Pane(Rect bounds, String[] command) throws IOException {
            this.bounds = bounds;
            int cols = Math.max(1, bounds.width() - 2), rows = Math.max(1, bounds.height() - 2);
            var env = new HashMap<>(System.getenv());
            env.put("TERM", "xterm-256color");
            env.remove("COLUMNS");
            env.remove("LINES");
            if (command.length == 0) {
                String shell = env.get("SHELL");
                if (shell == null || shell.isBlank()) shell = env.getOrDefault("ComSpec", "/bin/sh");
                command = new String[]{shell};
            }
            terminal = GhosttyTerminal.create(cols, rows);
            try {
                if (images != null) {
                    // The PTY reports cells, not pixels. Use an 8×16 logical cell for image sizing.
                    terminal.resize(cols, rows, CELL_WIDTH, CELL_HEIGHT);
                    terminal.graphics().setStorageLimit(32L << 20);
                }
                view = new TerminalWidget(terminal);
                terminal.effects().onWritePty(input::add);
                pty = new PtyProcessBuilder(command).setEnvironment(env).setRedirectErrorStream(true)
                        .setInitialColumns(cols).setInitialRows(rows).start();
                if (images != null) setPixelSize(pty, cols, rows);
            } catch (IOException | RuntimeException e) {
                terminal.close();
                workers.close();
                throw e;
            }
            reader = workers.submit(() -> {
                var in = pty.getInputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    terminal.write(chunk, 0, n);
                    repaint.set(true);
                }
                return null;
            });
            writer = workers.submit(() -> {
                var out = pty.getOutputStream();
                while (true) {
                    out.write(input.take());
                    out.flush();
                }
            });
        }

        boolean finished() throws InterruptedException {
            if (!reader.isDone() && !writer.isDone()) return false;
            try {
                (reader.isDone() ? reader : writer).get();
            } catch (ExecutionException e) {
                notice = "Pane " + id + " failed: " + e.getCause().getClass().getSimpleName();
            }
            return true;
        }

        void send(byte[] bytes) {
            // A stalled child must not abort the other sessions or block the UI.
            if (!input.offer(bytes)) notice = "Pane " + id + " busy: input rejected";
        }

        void focus(boolean gained) {
            byte[] bytes = terminal.input().encodeFocus(gained);
            if (bytes.length > 0) send(bytes);
        }

        @Override public void place(Rect area) {
            bounds = area;
        }

        void draw(Frame frame) {
            var area = bounds.inner(Margin.uniform(1));
            if (area.isEmpty()) return;
            if (area.width() != terminal.columns() || area.height() != terminal.rows()) {
                terminal.resize(area.width(), area.height());
                if (pty.isAlive() && (images == null || !setPixelSize(pty, area.width(), area.height()))) {
                    pty.setWinSize(new WinSize(area.width(), area.height()));
                }
            }
            String title = " " + id + " ";
            if (this == active) {
                if (pendingPaste != null) title += "Paste? y/N · May run commands ";
                else if (prefix) title += "v right · s below · o next · z zoom · x close ";
                else if (!notice.isEmpty()) title += notice + " ";
                else title += (zoom ? "zoom  " : "") + "Ctrl+B menu  Ctrl+] close ";
            }
            panel(title, widget(view)).rounded().borderColor(this == active ? Color.CYAN : Color.DARK_GRAY)
                    .render(frame, bounds, RenderContext.empty());
            if (this == active) view.placeCursor(frame);
        }

        @Override public void close() {
            writer.cancel(true);
            try (terminal; view; images; workers; var in = pty.getInputStream(); var out = pty.getOutputStream()) {
                if (pty.isAlive()) pty.destroyForcibly();
            } catch (IOException e) {
                notice = "Failed to close pane " + id;
            }
        }
    }

    private static void playback(boolean stdin) throws IOException {
        try (var terminal = GhosttyTerminal.create(48, 5);
             var view = new TerminalWidget(terminal)) {
            if (stdin) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = System.in.read(chunk)) != -1) terminal.write(chunk, 0, n);
            } else {
                terminal.write("\033[1mRelease build\033[0m  /  世界\r\n\r\n");
                terminal.write("Compiling 10%\r\033[2K\033[32m✓\033[0m Compiled\r\n");
                terminal.write("Testing   50%\r\033[2K\033[32m✓\033[0m Tests passed\r\n");
            }
            view.finishOutput();
            var panel = panel(" Ghostty ", widget(view)).rounded();
            var buffer = Buffer.empty(Rect.of(terminal.columns() + 2, terminal.rows() + 2));
            panel.render(Frame.forTesting(buffer), buffer.area(), RenderContext.empty());
            System.out.println(buffer.toAnsiString());
        }
    }
}
