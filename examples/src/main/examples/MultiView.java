//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-pty:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-tamboui:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-swing:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-javafx:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//DEPS dev.tamboui:tamboui-jline3-backend:0.7.0
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED,javafx.graphics

package examples;

import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Line;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dk.xam.ghostty.javafx.TerminalKeys;
import dk.xam.ghostty.pty.PtySession;
import dk.xam.ghostty.swing.TerminalView;
import dk.xam.ghostty.tamboui.KittyOverlay;
import dk.xam.ghostty.tamboui.TerminalWidget;
import dk.xam.ghostty.terminal.KittyPng;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.stage.Stage;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;

/** The host owns the session. Each attachment gets its own disposable render state. */
public final class MultiView {
    private static final int COLS = 80, ROWS = 24, BUTTON = 17;
    private final PtySession session;
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    private final AtomicBoolean fxPending = new AtomicBoolean();
    private TerminalWidget tuiView;
    private volatile JFrame swing;
    private volatile Stage fx;
    private dk.xam.ghostty.javafx.TerminalView fxView;

    private MultiView(PtySession session) {
        this.session = session;
        session.terminal().graphics().setStorageLimit(32L << 20);
        session.onOutput(() -> dirty.set(true));
    }

    public static void main(String[] args) throws Exception {
        boolean kitty = args.length > 0 && args[0].equals("--kitty");
        KittyPng.install();
        SwingUtilities.invokeAndWait(() -> {}); // Start AWT before Glass on macOS.
        Platform.startup(() -> Platform.setImplicitExit(false));
        var config = TuiConfig.builder().mouseCapture(true).bracketedPaste(true).noTick().build();
        try (var tui = TuiRunner.create(config); var session = new PtySession(COLS, ROWS);
             var images = kitty ? new KittyOverlay(tui.backend()) : null) {
            var demo = new MultiView(session);
            try {
                demo.toggle(1);
                demo.toggle(2);
                demo.toggle(3);
                session.start(Map.of(), kitty ? Arrays.copyOfRange(args, 1, args.length) : args);
                demo.run(tui, images);
            } finally {
                if (demo.tuiView != null) demo.tuiView.close();
                SwingUtilities.invokeAndWait(demo::closeSwing);
                onFx(() -> { if (demo.fx != null) demo.fx.close(); });
            }
        } finally {
            Platform.exit();
        }
    }

    private void run(TuiRunner tui, KittyOverlay images) throws Exception {
        long retry = 0;
        while (tui.isRunning() && !session.isFinished()) {
            if (tuiView != null && tuiView.scrollSelection()) dirty.set(true);
            if (dirty.getAndSet(false) || System.nanoTime() >= retry) {
                tui.draw(this::draw);
                if (images != null) {
                    if (tuiView == null) images.clear();
                    else tuiView.presentImages(images);
                    tui.backend().flush();
                }
                var window = swing;
                if (window != null) window.repaint();
                if (fx != null && fxPending.compareAndSet(false, true)) Platform.runLater(() -> {
                    fxPending.set(false);
                    if (fxView != null) fxView.refresh();
                });
                retry = System.nanoTime() + 250_000_000L; // Local selection, scrollback and stalled DEC 2026.
            }
            var event = tui.pollEvent(Duration.ofMillis(25));
            if (event == null) continue;
            dirty.set(true);
            if (event instanceof KeyEvent key && key.hasCtrl() && key.isChar(']')) break;
            int button = switch (event) {
                case KeyEvent key -> switch (key.code()) {
                    case F1 -> 1;
                    case F2 -> 2;
                    case F3 -> 3;
                    default -> 0;
                };
                case MouseEvent mouse when mouse.isPress() && mouse.isLeftButton()
                        && mouse.y() == 0 && mouse.x() < 3 * BUTTON -> 1 + mouse.x() / BUTTON;
                default -> 0;
            };
            if (button != 0) {
                if (!(event instanceof KeyEvent key) || key.isPress()) toggle(button);
            } else if (tuiView != null) tuiView.handle(event, session::send);
        }
    }

    private void draw(Frame frame) {
        var b = frame.buffer();
        String bar = " F1 TamboUI %-5s F2 Swing   %-5s F3 JavaFX  %-5s  Ctrl+] quit".formatted(
                tuiView == null ? "off" : "on", swing == null ? "off" : "on", fx == null ? "off" : "on");
        b.setLine(0, 0, Line.styled(bar, Style.EMPTY.bg(Color.hex("#20314c")).fg(Color.hex("#96e9f2")).bold()), b.width());
        if (b.height() < 2) return;
        if (tuiView == null) {
            b.setLine(0, 1, Line.styled("Session running. Press F1 to reattach here.", Style.EMPTY), b.width());
        } else {
            frame.renderWidget(tuiView, new Rect(0, 1, Math.min(COLS, b.width()), Math.min(ROWS, b.height() - 1)));
            tuiView.placeCursor(frame);
        }
    }

    private void toggle(int button) throws Exception {
        switch (button) {
            case 1 -> {
                if (tuiView == null) tuiView = new TerminalWidget(session.terminal());
                else {
                    tuiView.close();
                    tuiView = null;
                }
            }
            case 2 -> SwingUtilities.invokeAndWait(() -> {
                if (swing == null) openSwing();
                else closeSwing();
            });
            case 3 -> onFx(() -> {
                if (fx == null) openFx();
                else fx.close();
            });
        }
    }

    private void openSwing() {
        var frame = new JFrame("Swing · shared shell");
        var view = new TerminalView(session.terminal(), session::send, (cols, rows) -> {
            var size = frame.getContentPane().getSize();
            session.resizePty(cols, rows, size.width, size.height);
        });
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { closeSwing(); }
        });
        frame.setResizable(false);
        frame.setContentPane(view);
        frame.pack();
        frame.setLocationByPlatform(true);
        swing = frame;
        frame.setVisible(true);
        view.requestFocusInWindow();
    }

    private void closeSwing() {
        if (swing == null) return;
        ((TerminalView) swing.getContentPane()).close();
        swing.dispose();
        swing = null;
        dirty.set(true);
    }

    private void openFx() {
        var stage = new Stage();
        var view = new dk.xam.ghostty.javafx.TerminalView(session.terminal());
        view.setAutoResize(false);
        view.setMouseTarget(session::send);
        var keys = new TerminalKeys(session.terminal().input());
        view.setFocusTraversable(true);
        view.focusedProperty().addListener((_, _, focused) -> { if (!focused) keys.reset(); });
        view.addEventHandler(javafx.scene.input.KeyEvent.ANY, event -> {
            var bytes = keys.encode(event);
            if (bytes != null && bytes.length > 0) session.send(bytes);
        });
        stage.setOnHidden(_ -> {
            view.close();
            fxView = null;
            fx = null;
            dirty.set(true);
        });
        stage.setTitle("JavaFX · shared shell");
        stage.setResizable(false);
        stage.setScene(new Scene(view));
        fxView = view;
        fx = stage;
        stage.show();
        view.requestFocus();
    }

    private static void onFx(Runnable action) throws Exception {
        var task = new FutureTask<>(action, null);
        Platform.runLater(task);
        task.get();
    }
}
