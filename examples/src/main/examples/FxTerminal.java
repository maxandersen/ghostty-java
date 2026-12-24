//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-javafx:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-pty:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED,javafx.graphics

package examples;

import dk.xam.ghostty.javafx.TerminalKeys;
import dk.xam.ghostty.javafx.TerminalView;
import dk.xam.ghostty.pty.PtySession;
import dk.xam.ghostty.terminal.KittyPng;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.input.InputEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;

/** Run with no arguments for a shell, or pass a command and its arguments. */
public final class FxTerminal {
    public static void main(String[] args) {
        Application.launch(Demo.class, args);
    }

    public static final class Demo extends Application {
        private PtySession session;
        private TerminalView view;
        private Thread startup;
        private TerminalView.TerminalSize pendingSize;

        @Override public void start(Stage stage) {
            KittyPng.install();
            session = new PtySession(80, 24);
            session.terminal().graphics().setStorageLimit(32L << 20);
            view = new TerminalView(session.terminal());
            view.setOnTerminalResize(size -> {
                if (startup == null) resize(size);
                else pendingSize = size;
            });
            wireInput();

            var pending = new AtomicBoolean();
            session.onOutput(() -> {
                if (pending.compareAndSet(false, true)) Platform.runLater(() -> {
                    pending.set(false);
                    if (view == null) return;
                    view.refresh();
                    var status = session.status();
                    var title = status.title();
                    if (title == null || title.isBlank()) title = status.cwd();
                    stage.setTitle(title == null || title.isBlank() ? "Ghostty JavaFX" : title);
                });
            });
            stage.setTitle("Ghostty JavaFX");
            stage.setScene(new Scene(view));
            stage.show(); // First layout supplies the PTY's initial pixel dimensions.
            view.requestFocus();

            var command = getParameters().getRaw().toArray(String[]::new);
            startup = Thread.startVirtualThread(() -> {
                try {
                    session.start(Map.of(), command);
                    Platform.runLater(() -> {
                        startup = null;
                        if (view != null && pendingSize != null) resize(pendingSize);
                    });
                    session.completion().whenCompleteAsync((_, error) -> finish(stage, error), Platform::runLater);
                } catch (IOException | RuntimeException error) {
                    Platform.runLater(() -> finish(stage, error));
                }
            });
        }

        private void resize(TerminalView.TerminalSize size) {
            session.resizePty(size.columns(), size.rows(), size.widthPx(), size.heightPx());
        }

        private void wireInput() {
            var keys = new TerminalKeys(session.terminal().input());
            var mouse = view.mouse();
            view.setFocusTraversable(true);
            view.focusedProperty().addListener((_, _, focused) -> {
                if (!focused) {
                    keys.reset();
                    mouse.reset();
                }
            });
            view.setPasteTarget(session::send, _ -> false); // Reject unsafe pastes.
            view.addEventHandler(KeyEvent.ANY, event -> {
                if (event.getCode() == KeyCode.V && event.isShortcutDown() && event.isShiftDown()) {
                    if (event.getEventType() == KeyEvent.KEY_PRESSED) view.pasteClipboard();
                    event.consume();
                } else {
                    send(event, keys.encode(event));
                }
            });
            view.addEventHandler(MouseEvent.ANY, event -> {
                var bytes = mouse.encode(event, event.isShiftDown());
                if (bytes == null && mouse.select(event)) {
                    view.refresh();
                    event.consume();
                } else {
                    send(event, bytes);
                }
            });
            view.setOnScroll(event -> {
                var bytes = mouse.encode(event, event.isShiftDown());
                if (bytes != null && bytes.length == 0) view.refresh();
                send(event, bytes);
            });
        }

        private void send(InputEvent event, byte[] bytes) {
            if (bytes == null) return;
            if (bytes.length > 0) session.send(bytes);
            event.consume();
        }

        private void finish(Stage stage, Throwable error) {
            if (view == null) return;
            if (error != null) error.printStackTrace();
            view.finishOutput();
            stage.close();
        }

        @Override public void stop() throws Exception {
            if (view != null) view.close();
            view = null;
            if (startup != null) startup.join(); // Don't close the session while spawning the child.
            if (session != null) session.close();
        }
    }
}
