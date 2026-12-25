//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-swing:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-pty:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dk.xam.ghostty.pty.PtySession;
import dk.xam.ghostty.swing.TerminalView;
import dk.xam.ghostty.terminal.KittyPng;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SwingTerminal {
    public static void main(String[] args) throws Exception {
        KittyPng.install();
        SwingUtilities.invokeAndWait(() -> open(args));
    }

    private static void open(String[] command) {
        var session = new PtySession(80, 24);
        var terminal = session.terminal();
        terminal.graphics().setStorageLimit(32L << 20);
        var cell = new Dimension();
        var view = new TerminalView(terminal, session::send, (cols, rows) ->
                session.resizePty(cols, rows, cols * cell.width, rows * cell.height));
        var size = view.getPreferredSize();
        cell.setSize(size.width / terminal.columns(), size.height / terminal.rows());
        var frame = new JFrame("Ghostty Swing");
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                try (session; view) {
                    // Detach the view before stopping the session.
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
        });
        session.onOutput(view::repaint);
        var pendingTitle = new AtomicBoolean();
        session.onStatusChanged(_ -> {
            if (pendingTitle.compareAndSet(false, true)) SwingUtilities.invokeLater(() -> {
                pendingTitle.set(false);
                var status = session.status();
                String title = status.title().isBlank() ? status.cwd() : status.title();
                frame.setTitle(title.isBlank() ? "Ghostty Swing" : title);
            });
        });
        frame.add(view);
        frame.pack();
        try {
            session.start(Map.of(), command);
        } catch (IOException | RuntimeException error) {
            frame.dispose();
            throw new IllegalStateException("Cannot launch terminal", error);
        }
        session.completion().whenCompleteAsync((_, failure) -> {
            if (failure != null) failure.printStackTrace();
            frame.dispose();
        }, SwingUtilities::invokeLater);
        frame.setVisible(true);
        view.requestFocusInWindow();
    }
}
