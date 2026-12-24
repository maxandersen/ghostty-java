//JAVA 25+
//SOURCES ../../../../ghostty-javafx/src/main/java/dk/xam/ghostty/javafx/KittyPng.java
//DEPS ../../../../ghostty-swing/target/ghostty-swing-0.1.0-SNAPSHOT.jar
//DEPS ../../../../ghostty-vt/target/ghostty-vt-0.1.0-SNAPSHOT.jar
//DEPS ../../../../ghostty-vt-ffm/target/ghostty-vt-ffm-0.1.0-SNAPSHOT.jar
//DEPS ../../../../ghostty-vt-natives/target/ghostty-vt-natives-0.1.0-SNAPSHOT.jar
//DEPS org.jetbrains.pty4j:pty4j:0.13.12
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import dk.xam.ghostty.javafx.KittyPng;
import dk.xam.ghostty.swing.TerminalView;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.PtyWriter;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.util.HashMap;
import java.util.concurrent.FutureTask;

public final class SwingTerminal {
    public static void main(String[] args) throws Exception {
        KittyPng.install();
        var env = new HashMap<>(System.getenv());
        env.put("TERM", "xterm-256color");
        String[] command = args.length == 0 ? new String[]{env.getOrDefault("SHELL", "/bin/sh"), "-i"} : args;
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            terminal.graphics().setStorageLimit(32L << 20);
            run(terminal, new PtyProcessBuilder(command).setEnvironment(env).setInitialColumns(80).setInitialRows(24).start());
        }
    }

    private static void run(GhosttyTerminal terminal, PtyProcess pty) throws Exception {
        try {
            // Programs can query the PTY before the first Swing layout supplies actual cell metrics.
            setPixelSize(pty, 80, 24, new Dimension(8, 16));
            var output = pty.getOutputStream();
            PtyWriter send = bytes -> {
                try {
                    synchronized (output) {
                        output.write(bytes);
                        output.flush();
                    }
                } catch (IOException e) {
                    if (pty.isAlive()) e.printStackTrace();
                }
            };
            terminal.effects().onWritePty(send);
            var open = new FutureTask<>(() -> open(terminal, pty, send));
            SwingUtilities.invokeLater(open);
            var view = open.get();
            try (var input = pty.getInputStream()) {
                byte[] buffer = new byte[16384];
                for (int n; (n = input.read(buffer)) != -1;) {
                    terminal.write(buffer, 0, n);
                    view.repaint();
                }
            } finally {
                SwingUtilities.invokeAndWait(() -> {
                    var window = SwingUtilities.getWindowAncestor(view);
                    if (window != null) window.dispose();
                    view.close();
                });
            }
        } finally {
            if (pty.isAlive()) pty.destroyForcibly();
        }
    }

    private static TerminalView open(GhosttyTerminal terminal, PtyProcess pty, PtyWriter send) {
        var cell = new Dimension();
        var view = new TerminalView(terminal, send, (cols, rows) -> {
            if (pty.isAlive() && !setPixelSize(pty, cols, rows, cell)) pty.setWinSize(new WinSize(cols, rows));
        });
        var size = view.getPreferredSize();
        cell.setSize(size.width / terminal.columns(), size.height / terminal.rows());
        var frame = new JFrame("Ghostty Swing");
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                // Interactive shells can ignore SIGTERM and keep the PTY reader blocked.
                if (pty.isAlive()) pty.destroyForcibly();
            }
        });
        frame.add(view);
        frame.pack();
        frame.setVisible(true);
        view.requestFocusInWindow();
        return view;
    }

    // Pty4J drops ws_xpixel/ws_ypixel. icat reads them from the PTY, not via a VT query.
    private static boolean setPixelSize(PtyProcess process, int cols, int rows, Dimension cell) {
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
                    (short) Math.min(65535, cols * cell.width), (short) Math.min(65535, rows * cell.height));
            return (int) ioctl.invokeExact(unix.getPty().getMasterFD(), request, size) == 0;
        } catch (Throwable failure) {
            if (failure instanceof Error error) throw error;
            return false;
        }
    }
}
