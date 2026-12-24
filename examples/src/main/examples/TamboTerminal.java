//JAVA 25+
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
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.RenderContext;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.ResizeEvent;
import dk.xam.ghostty.tamboui.TerminalWidget;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalMode;

import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static dev.tamboui.toolkit.Toolkit.panel;
import static dev.tamboui.toolkit.Toolkit.widget;

/** A live shell in a TamboUI panel. Ctrl+] closes the session; pass - for recorded input. */
public class TamboTerminal {
    public static void main(String[] args) throws Exception {
        if (args.length == 1 && (args[0].equals("-") || args[0].equals("--sample"))) {
            playback(args[0].equals("-"));
            return;
        }
        var config = TuiConfig.builder().mouseCapture(true).bracketedPaste(true).noTick().build();
        try (var tui = TuiRunner.create(config)) {
            var size = tui.backend().size();
            int cols = Math.max(1, size.width() - 2), rows = Math.max(1, size.height() - 2);
            try (var terminal = GhosttyTerminal.create(cols, rows);
                 var view = new TerminalWidget(terminal)) {
                var env = new HashMap<>(System.getenv());
                env.put("TERM", "xterm-256color");
                env.remove("COLUMNS");
                env.remove("LINES");
                String shell = System.getenv("SHELL");
                if (shell == null || shell.isBlank()) shell = env.getOrDefault("ComSpec", "/bin/sh");
                String[] command = args.length == 0 ? new String[]{shell} : args;
                var pty = new PtyProcessBuilder(command).setEnvironment(env).setRedirectErrorStream(true)
                        .setInitialColumns(cols).setInitialRows(rows).start();
                session(tui, terminal, view, pty);
            }
        }
    }

    private static void session(TuiRunner tui, GhosttyTerminal terminal, TerminalWidget view, PtyProcess pty) throws Exception {
        var panel = panel(" Ghostty  │  Ctrl+] close ", widget(view)).rounded();
        var repaint = new AtomicBoolean(true);
        // Serialize keystrokes and terminal replies without blocking a native callback on PTY I/O.
        var input = new ArrayBlockingQueue<byte[]>(1024);
        terminal.effects().onWritePty(input::add);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var reader = workers.submit(() -> {
                var in = pty.getInputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) != -1) {
                    terminal.write(chunk, 0, n);
                    repaint.set(true);
                }
                return null;
            });
            var writer = workers.submit(() -> {
                var out = pty.getOutputStream();
                while (true) {
                    out.write(input.take());
                    out.flush();
                }
            });
            try {
                while (tui.isRunning()) {
                    if (reader.isDone()) { reader.get(); break; }
                    if (writer.isDone()) { writer.get(); break; }
                    if (repaint.getAndSet(false) || terminal.mode(TerminalMode.SYNCHRONIZED_OUTPUT)) {
                        tui.draw(frame -> {
                            var area = frame.area().inner(Margin.uniform(1));
                            if (area.isEmpty()) return;
                            if (area.width() != terminal.columns() || area.height() != terminal.rows()) {
                                terminal.resize(area.width(), area.height());
                                pty.setWinSize(new WinSize(area.width(), area.height()));
                            }
                            panel.render(frame, frame.area(), RenderContext.empty());
                            view.placeCursor(frame);
                        });
                    }
                    var event = tui.pollEvent(Duration.ofMillis(20));
                    if (event instanceof KeyEvent key && key.hasCtrl() && key.isChar(']')) break;
                    if (event == null) continue;
                    if (event instanceof ResizeEvent || view.handle(event, input::add)) repaint.set(true);
                }
            } finally {
                writer.cancel(true);
                if (pty.isAlive()) pty.destroyForcibly();
                pty.getInputStream().close();
                pty.getOutputStream().close();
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
