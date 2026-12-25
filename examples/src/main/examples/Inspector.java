//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-pty:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-tamboui:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//DEPS dev.tamboui:tamboui-jline3-backend:0.7.0
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Line;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.PasteEvent;
import dk.xam.ghostty.pty.PtySession;
import dk.xam.ghostty.tamboui.KittyOverlay;
import dk.xam.ghostty.tamboui.TerminalWidget;
import dk.xam.ghostty.terminal.KittyPng;
import dk.xam.ghostty.terminal.TerminalLink;
import dk.xam.ghostty.terminal.TerminalStatus;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalMode;
import dk.xam.ghostty.vt.TerminalProgress;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** A live shell with the terminal's state alongside it. Click a cell to sample the grid. */
public class Inspector {
    private static final Style BAR = Style.EMPTY.bg(Color.hex("#20314c")).fg(Color.hex("#96e9f2")).bold();
    private static final Style PANEL = Style.EMPTY.bg(Color.hex("#141e30")).fg(Color.hex("#d1ddf5"));
    private static final Style ACCENT = PANEL.fg(Color.hex("#73e2b0")).bold();
    private static final Style LABEL = PANEL.fg(Color.hex("#95aaca"));
    private final ArrayDeque<String> events = new ArrayDeque<>();
    private TerminalStatus previous;
    private List<String> sample = List.of();
    private String notice = "";
    private Rect grid;

    Inspector(PtySession session) {
        previous = session.status();
        session.onStatusChanged(this::report);
    }

    public static void main(String[] args) throws Exception {
        boolean kitty = args.length > 0 && args[0].equals("--kitty");
        if (kitty) {
            args = java.util.Arrays.copyOfRange(args, 1, args.length);
            KittyPng.install();
        }
        var config = TuiConfig.builder().mouseCapture(true).bracketedPaste(true).noTick().build();
        try (var tui = TuiRunner.create(config)) {
            var size = tui.backend().size();
            var area = grid(size.width(), size.height());
            try (var session = new PtySession(area.width(), area.height());
                 var view = new TerminalWidget(session.terminal());
                 var images = kitty ? new KittyOverlay(tui.backend()) : null) {
                if (kitty) session.terminal().graphics().setStorageLimit(32L << 20);
                var inspector = new Inspector(session);
                var dirty = new AtomicBoolean(true);
                session.onOutput(() -> dirty.set(true));
                session.start(Map.of(), args);
                long nextRefresh = 0;
                while (tui.isRunning() && !session.isFinished()) {
                    if (dirty.getAndSet(false) || System.nanoTime() >= nextRefresh) {
                        tui.draw(frame -> inspector.draw(frame, session, view));
                        if (images != null) {
                            view.presentImages(images);
                            tui.backend().flush();
                        }
                        // Foreground process changes don't necessarily produce terminal output.
                        nextRefresh = System.nanoTime() + 250_000_000L;
                    }
                    var event = tui.pollEvent(Duration.ofMillis(25));
                    if (event == null) continue;
                    dirty.set(true);
                    if (event instanceof KeyEvent key && key.hasCtrl() && key.isChar(']')) break;
                    if (event instanceof MouseEvent mouse) {
                        if (mouse.isPress() && mouse.isLeftButton() && inspector.grid.contains(mouse.x(), mouse.y())
                                && (!session.terminal().mouseTracking() || mouse.modifiers().shift())) {
                            inspector.sample = inspect(session.terminal(), mouse.x(), mouse.y() - inspector.grid.y());
                            continue;
                        }
                    } else if (event instanceof KeyEvent || event instanceof PasteEvent) {
                        inspector.sample = List.of();
                        inspector.notice = "";
                    }
                    view.handle(event, bytes -> {
                        if (!session.offer(bytes)) inspector.notice = "Input queue full";
                    }, _ -> {
                        inspector.notice = "Unsafe paste declined";
                        return false;
                    });
                }
            }
        }
    }

    private static Rect grid(int width, int height) {
        int side = width >= 70 && height >= 12 ? Math.min(37, width / 3) : 0;
        int top = height >= 2 ? 1 : 0;
        int bottom = height >= 10 ? Math.clamp(height - 18, 4, 7) : 0;
        return new Rect(0, top, Math.max(1, width - side), Math.max(1, height - top - bottom));
    }

    // Called inside terminal.write. Copy only the newest few reports, never call the UI here.
    private synchronized void report(TerminalStatus s) {
        if (!s.cwd().equals(previous.cwd())) log("7", s.cwd());
        if (!s.title().equals(previous.title())) log("0/2", s.title());
        if (s.prompt() != previous.prompt()) {
            var p = s.prompt();
            log("133", p.kind() + (p.exitCode() == null ? "" : "  exit " + p.exitCode())
                    + (p.command() == null ? "" : "  " + p.command()));
        }
        if (s.progress() != previous.progress()) {
            var p = s.progress();
            log("9;4", p.state() + (p.progress() == null ? "" : "  " + p.progress() + "%"));
        }
        if (s.program() != previous.program()) log("7501", s.program().id() + "  " + s.program().state());
        previous = s;
    }

    private void log(String osc, String message) {
        if (events.size() == 6) events.removeFirst();
        events.addLast("OSC %-5s %s".formatted(osc, message));
    }

    private synchronized List<String> recent(int count) {
        return events.stream().skip(Math.max(0, events.size() - count)).toList();
    }

    static List<String> inspect(GhosttyTerminal terminal, int x, int y) {
        try (var state = terminal.createRenderState()) {
            state.update();
            var cell = state.row(y).cell(x);
            var style = cell.style();
            var colors = state.colors();
            int fg = cell.foregroundRgb(), bg = cell.backgroundRgb();
            var link = TerminalLink.at(state, x, y, 0);
            return List.of("(%d,%d)  %s  %s".formatted(x, y, cell.width(), style.invisible() ? "hidden" :
                            !cell.isEmpty() ? "U+%04X  %s".formatted(cell.codePoint(), cell.text()) : "blank"),
                    "FG #%06X   BG #%06X".formatted(fg < 0 ? colors.foreground() : fg, bg < 0 ? colors.background() : bg)
                            + (style.bold() ? "   bold" : "") + (style.italic() ? "   italic" : "")
                            + (style.inverse() ? "   inverse" : "") + "   underline: " + style.underline(),
                    link == null ? "No OSC 8 link" : "OSC 8   " + link.label() + "  →  " + link.target());
        }
    }

    void draw(Frame frame, PtySession session, TerminalWidget view) {
        var b = frame.buffer();
        var t = session.terminal();
        grid = grid(b.width(), b.height());
        if (grid.width() != t.columns() || grid.height() != t.rows()) session.resize(grid.width(), grid.height());
        b.fill(b.area(), new Cell(" ", PANEL));
        frame.renderWidget(view, grid);
        view.placeCursor(frame);
        var status = session.status();
        int x = grid.width();
        String hint = t.mouseTracking() ? "Shift+click to inspect" : "Click a cell to inspect";
        if (grid.y() > 0) bar(b, 0, " GHOSTTY / INSPECTOR    Ctrl+] quit    " + (notice.isEmpty() ? hint : notice));
        if (x < b.width()) {
            var process = session.foregroundProcess();
            var cursor = view.cursor();
            int y = 1;
            line(b, x, y++, " SESSION", ACCENT);
            field(b, x, y++, "Process", process.map(p -> p.info().command().map(c -> Path.of(c).getFileName().toString()).orElse("?") + "  " + p.pid()).orElse("—"));
            field(b, x, y++, "Title", status.title());
            field(b, x, y++, "Exit", status.lastExitCode());
            field(b, x, y++, "Grid", t.columns() + " × " + t.rows());
            field(b, x, y++, "Screen", t.activeScreen());
            field(b, x, y++, "Cursor", cursor == null || !cursor.inViewport() ? "offscreen" : cursor.x() + "," + cursor.y());
            field(b, x, y++, "History", t.scrollback().scrollbackRows());
            field(b, x, y++, "Prompt", status.prompt() == null ? null : status.prompt().kind());
            line(b, x, y++, " MODES", ACCENT);
            mode(b, x, y++, "Mouse reporting", t.mouseTracking());
            mode(b, x, y++, "Bracketed paste", t.mode(TerminalMode.BRACKETED_PASTE));
            mode(b, x, y++, "Cursor visible", t.cursorVisible());
            mode(b, x, y++, "Focus events", t.mode(TerminalMode.FOCUS_EVENT));
            mode(b, x, y++, "Auto wrap", t.mode(TerminalMode.WRAPAROUND));
            var progress = status.progress();
            if (progress != null && progress.progress() != null && progress.state() != TerminalProgress.State.REMOVE) {
                int width = b.width() - x - 3;
                int filled = width * Math.clamp(progress.progress(), 0, 100) / 100;
                line(b, x, ++y, " PROGRESS   " + progress.progress() + "%", ACCENT);
                line(b, x, ++y, " " + "━".repeat(filled) + "┄".repeat(width - filled), ACCENT);
            }
        }
        if (grid.bottom() < b.height()) {
            int y = grid.bottom();
            b.fill(new Rect(0, y, b.width(), b.height() - y), new Cell(" ", PANEL));
            String directory = status.cwd().isEmpty() ? "OSC reports" : status.cwd();
            bar(b, y++, sample.isEmpty() ? " EVENTS   /   " + directory : " CELL   /   Type to return to events");
            for (String message : sample.isEmpty() ? recent(b.height() - y) : sample) line(b, 0, y++, " " + message, PANEL);
        }
    }

    private static void bar(Buffer b, int y, String text) {
        b.fill(new Rect(0, y, b.width(), 1), new Cell(" ", BAR));
        line(b, 0, y, text, BAR);
    }

    private static void field(Buffer b, int x, int y, String label, Object value) {
        line(b, x, y, " " + label, LABEL);
        line(b, x + 10, y, value == null || value.toString().isBlank() ? "—" : value.toString(), PANEL);
    }

    private static void mode(Buffer b, int x, int y, String name, boolean on) {
        line(b, x, y, (on ? " ● " : " ○ ") + name, on ? ACCENT : LABEL);
    }

    private static final java.util.regex.Pattern CONTROLS = java.util.regex.Pattern.compile("\\p{Cc}");

    private static void line(Buffer b, int x, int y, String text, Style style) {
        // Child-controlled titles, links and reports must never escape into the outer terminal.
        if (y < b.height()) b.setLine(x, y, Line.styled(CONTROLS.matcher(text).replaceAll(" "), style), b.width() - x);
    }
}
