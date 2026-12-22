package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.GhosttyTerminal;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.text.Font;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalViewTest {
    private static String move(TerminalMouse mouse, int x, int y) {
        var event = TerminalMouseTest.pointer(javafx.scene.input.MouseEvent.MOUSE_MOVED, x, y);
        return new String(mouse.encode(event, false), java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test void redrawAndReattachWithoutLosingTerminalState() throws Exception {
        var test = new FutureTask<Void>(() -> {
            try (var terminal = GhosttyTerminal.create(12, 3)) {
                terminal.setDefaultColors(0xffffff, 0x101010);
                terminal.write("\033[48;2;200;30;20m \033[0m\r\nA界e\u0301");
                var font = Font.font("Monospaced", 16);
                try (var view = new TerminalView(terminal, font)) {
                    var before = view.snapshot(null, null);
                    assertEquals(0xffc81e14, before.getPixelReader().getArgb(1, 1));
                    terminal.selection().start(0, 0, dk.xam.ghostty.vt.Selection.Unit.CELL);
                    view.refresh();
                    assertNotEquals(0xffc81e14, view.snapshot(null, null).getPixelReader().getArgb(1, 1));
                    terminal.selection().clear();
                    view.refresh();
                    assertEquals(0xffc81e14, view.snapshot(null, null).getPixelReader().getArgb(1, 1));
                    int w = (int) view.cellWidth(), h = (int) view.cellHeight();
                    boolean ink = false;
                    for (int x = 0; x < w; x++) for (int y = h; y < 2 * h; y++)
                        ink |= before.getPixelReader().getArgb(x, y) != 0xff101010;
                    assertTrue(ink, "expected painted text");
                    terminal.write("\033[2;1H\033[2K");
                    view.refresh();
                    var after = view.snapshot(null, null).getPixelReader();
                    assertEquals(0xffc81e14, after.getArgb(1, 1));
                    assertEquals(0xff101010, after.getArgb(w / 2, h + h / 2));
                    terminal.write("\033[?1003h\033[?1006h");
                    var mouse = view.mouse();
                    assertEquals("\033[<35;12;3M", move(mouse, 15 * w, 3 * h));
                    terminal.resize(16, 4);
                    view.refresh();
                    assertEquals(16 * w, view.snapshot(null, null).getWidth());
                    assertEquals("\033[<35;16;4M", move(mouse, 15 * w, 3 * h));
                    terminal.write("\033[?1016h");
                    assertEquals("\033[<35;5;6M", move(mouse, 5, 6));
                    assertEquals("\033[<35;6;6M", move(mouse, 6, 6));
                }
                assertFalse(terminal.isClosed());
                terminal.write("\033[H\033[48;2;12;34;56m ");
                try (var view = new TerminalView(terminal, font)) {
                    assertEquals(0xff0c2238, view.snapshot(null, null).getPixelReader().getArgb(1, 1));
                }
            }
            return null;
        });
        Platform.startup(test);
        try {
            test.get(15, TimeUnit.SECONDS);
        } finally {
            Platform.exit();
        }
    }
}
