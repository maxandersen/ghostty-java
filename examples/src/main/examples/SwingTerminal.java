//JAVA 25+
//DEPS ../../../../ghostty-swing/target/ghostty-swing-0.1.0-SNAPSHOT.jar
//DEPS ../../../../ghostty-vt/target/ghostty-vt-0.1.0-SNAPSHOT.jar
//DEPS ../../../../ghostty-vt-ffm/target/ghostty-vt-ffm-0.1.0-SNAPSHOT.jar
//DEPS ../../../../ghostty-vt-natives/target/ghostty-vt-natives-0.1.0-SNAPSHOT.jar
//DEPS org.jetbrains.pty4j:pty4j:0.13.12
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import dk.xam.ghostty.swing.TerminalView;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.PtyWriter;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.HashMap;
import java.util.concurrent.FutureTask;

public final class SwingTerminal {
    public static void main(String[] args) throws Exception {
        var env = new HashMap<>(System.getenv());
        env.put("TERM", "xterm-256color");
        String[] command = args.length == 0 ? new String[]{env.getOrDefault("SHELL", "/bin/sh"), "-i"} : args;
        var pty = new PtyProcessBuilder(command).setEnvironment(env).setInitialColumns(80).setInitialRows(24).start();
        try (var terminal = GhosttyTerminal.create(80, 24)) {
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
        var view = new TerminalView(terminal, send, (cols, rows) -> {
            if (pty.isAlive()) pty.setWinSize(new WinSize(cols, rows));
        });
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
}
