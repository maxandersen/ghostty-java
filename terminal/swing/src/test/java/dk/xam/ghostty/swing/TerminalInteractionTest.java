package dk.xam.ghostty.swing;

import dk.xam.ghostty.vt.GhosttyTerminal;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import static java.awt.event.KeyEvent.*;
import static java.awt.event.MouseEvent.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class TerminalInteractionTest {
    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();
    private final Clipboard clipboard = new Clipboard("test");
    private int accesses;
    private TerminalView view;
    private int width;

    private void withView(java.util.function.Consumer<GhosttyTerminal> test) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (var terminal = GhosttyTerminal.create(12, 4);
                 var component = new TerminalView(terminal, sent::writeBytes, _ -> {}, TerminalView.defaultFont(), () -> {
                     accesses++;
                     return clipboard;
                 })) {
                view = component;
                view.setSize(view.getPreferredSize());
                view.doLayout();
                width = view.getWidth() / 12;
                test.accept(terminal);
            }
        });
    }

    private void key(int mods, int code) {
        view.processKeyEvent(new KeyEvent(view, KEY_PRESSED, 0, mods, code, CHAR_UNDEFINED));
    }

    private void mouse(int type, int column, int mods, int clicks) {
        boolean drag = type == MOUSE_DRAGGED;
        view.dispatchEvent(new MouseEvent(view, type, 0, mods | (drag ? BUTTON1_DOWN_MASK : 0),
                column * width + 1, 1, clicks, false, drag || type == MOUSE_MOVED ? NOBUTTON : BUTTON1));
    }

    private void wheel(int mods, double rotation) {
        view.dispatchEvent(new MouseWheelEvent(view, MOUSE_WHEEL, 0, mods, 1, 1, 0, 0, 0, false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, (int) rotation, rotation));
    }

    @Test void selectionShapeIsFixedAtPress() throws Exception {
        withView(t -> {
            t.write("> abc\r\n> def");
            view.setSelectionShape(dk.xam.ghostty.terminal.SelectionGesture.Shape.RECTANGLE);
            mouse(MOUSE_PRESSED, 2, 0, 1);
            view.setSelectionShape(dk.xam.ghostty.terminal.SelectionGesture.Shape.LINEAR);
            view.dispatchEvent(new MouseEvent(view, MOUSE_DRAGGED, 0, BUTTON1_DOWN_MASK,
                    3 * width + 1, view.getHeight() / 4 + 1, 1, false, NOBUTTON));
            mouse(MOUSE_RELEASED, 3, 0, 1);
            assertEquals("ab\nde", t.selection().text());
        });
    }

    @Test void selectionHighlightAndClipboardAreExplicit() throws Exception {
        withView(t -> {
            t.setDefaultColors(0xffffff, 0x101010);
            t.write("hello world\033]52;c;dGVzdA==\007\033]52;c;?\007");
            var image = new BufferedImage(view.getWidth(), view.getHeight(), BufferedImage.TYPE_INT_RGB);
            var g = image.createGraphics();
            try {
                view.paint(g);
                mouse(MOUSE_PRESSED, 0, 0, 1);
                mouse(MOUSE_DRAGGED, 4, 0, 1);
                mouse(MOUSE_RELEASED, 4, 0, 1);
                view.paint(g);
                assertEquals(0xffffffff, image.getRGB(1, 1));
                view.setSelectionColors(-1, 0x123456);
                view.paint(g);
                assertEquals(0xff123456, image.getRGB(1, 1));
                assertEquals("hello", t.selection().text());
                key(CTRL_DOWN_MASK, VK_C);
                assertEquals("\3", sent.toString(UTF_8));
                assertEquals(0, accesses);
                key(META_DOWN_MASK, VK_C);
                key(CTRL_DOWN_MASK | SHIFT_DOWN_MASK, VK_V);
                assertEquals("\3hello", sent.toString(UTF_8));
                for (int n : new int[]{2, 3, 1}) {
                    mouse(MOUSE_PRESSED, 6, 0, n);
                    mouse(MOUSE_RELEASED, 6, 0, n);
                    assertEquals(n == 2 ? "world" : n == 3 ? "hello world" : "", t.selection().text());
                }
                view.paint(g);
                assertEquals(0xff101010, image.getRGB(1, 1));
                key(CTRL_DOWN_MASK | SHIFT_DOWN_MASK, VK_C);
                assertEquals(2, accesses);
                key(META_DOWN_MASK, VK_V);
                assertEquals("\3hellohello", sent.toString(UTF_8));
            } finally {
                g.dispose();
            }
        });
    }

    @Test void pasteChecksSafetyAndRechecksLifetimeAfterConfirmation() throws Exception {
        withView(t -> {
            t.write("\033[?2004h");
            clipboard.setContents(new StringSelection("run\n"), null);
            view.setConfirmUnsafePaste(text -> false);
            key(META_DOWN_MASK, VK_V);
            assertEquals(0, sent.size());
            view.setConfirmUnsafePaste(text -> text.equals("run\n"));
            key(META_DOWN_MASK, VK_V);
            assertEquals("\033[200~run\n\033[201~", sent.toString(UTF_8));
            sent.reset();
            view.setConfirmUnsafePaste(text -> { view.close(); return true; });
            view.pasteText("run\n");
            assertEquals(0, sent.size());
        });
    }

    @Test void pressOwnsDragAndReleaseEvenWhenShiftChanges() throws Exception {
        withView(t -> {
            t.write("hello world\033[?1002h\033[?1006h");
            mouse(MOUSE_PRESSED, 0, SHIFT_DOWN_MASK, 1);
            mouse(MOUSE_DRAGGED, 4, 0, 1);
            mouse(MOUSE_RELEASED, 4, 0, 1);
            assertEquals("hello", t.selection().text());
            mouse(MOUSE_PRESSED, 1, 0, 1);
            mouse(MOUSE_DRAGGED, 2, 0, 1);
            mouse(MOUSE_DRAGGED, 2, 0, 1);
            mouse(MOUSE_RELEASED, 20, SHIFT_DOWN_MASK, 1);
            assertEquals("\033[<0;2;1M\033[<32;3;1M\033[<4;12;1m", sent.toString(UTF_8));
            t.write("\033[?1003h");
            mouse(MOUSE_MOVED, 1, 0, 0);
            assertTrue(sent.toString(UTF_8).endsWith("\033[<35;2;1M"));
        });
    }

    @Test void wheelAndKeyboardNavigateHistoryWithoutLeakingReports() throws Exception {
        withView(t -> {
            t.write("line\r\n".repeat(20));
            var history = t.scrollback();
            long bottom = history.scrollbar().offset();
            wheel(0, -2);
            assertEquals(bottom - 2, history.scrollbar().offset());
            t.write("\033[?1000h\033[?1006h");
            wheel(0, -0.5);
            wheel(0, -0.5);
            wheel(0, 2);
            assertEquals(bottom - 2, history.scrollbar().offset());
            wheel(SHIFT_DOWN_MASK, 1);
            assertEquals(bottom - 1, history.scrollbar().offset());
            key(SHIFT_DOWN_MASK, VK_HOME);
            assertEquals(0, history.scrollbar().offset());
            key(SHIFT_DOWN_MASK, VK_PAGE_DOWN);
            assertEquals(4, history.scrollbar().offset());
            key(SHIFT_DOWN_MASK, VK_END);
            assertTrue(history.viewportAtBottom());
            key(SHIFT_DOWN_MASK, VK_PAGE_UP);
            assertEquals(bottom - 4, history.scrollbar().offset());
            key(0, VK_ENTER);
            assertTrue(history.viewportAtBottom());
            assertEquals("\033[<64;1;1M\033[<65;1;1M\033[<65;1;1M\r", sent.toString(UTF_8));
        });
    }
}
