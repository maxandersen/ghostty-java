package dk.xam.ghostty.swing;

import dk.xam.ghostty.vt.GhosttyTerminal;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import dk.xam.ghostty.terminal.TerminalSize;
import java.awt.event.MouseEvent;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static java.awt.event.KeyEvent.*;
import static org.junit.jupiter.api.Assertions.*;

class TerminalViewTest {
    @Test void usesInstalledNerdFontForIconsAndAcceptsCustomGridFont() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var font = new Font(Font.MONOSPACED, Font.PLAIN, 20);
            try (var terminal = GhosttyTerminal.create(10, 2);
                 var view = new TerminalView(terminal, _ -> {}, _ -> {});
                 var custom = new TerminalView(terminal, _ -> {}, _ -> {}, font)) {
                var families = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
                if (java.util.List.of(families).contains("JetBrainsMono Nerd Font Mono")) {
                    assertEquals("JetBrainsMono Nerd Font Mono", view.getFont().getFamily());
                    assertTrue(view.getFont().canDisplay(0xe674)); // eza XML icon
                }
                assertEquals(font, custom.getFont());
                assertEquals(10 * custom.getFontMetrics(font).charWidth('M'), custom.getPreferredSize().width);
            }
        });
    }

    @Test void paintsDamageAndMovesCursorWithoutLeavingATrail() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try (var terminal = GhosttyTerminal.create(4, 2)) {
                terminal.setDefaultColors(0xffffff, 0x101010);
                try (var view = new TerminalView(terminal, bytes -> {}, _ -> {})) {
                    view.setSize(view.getPreferredSize());
                    var image = new BufferedImage(view.getWidth(), view.getHeight(), BufferedImage.TYPE_INT_RGB);
                    var g = image.createGraphics();
                    try {
                        terminal.write("\033[48;2;12;34;56m \033[0m");
                        view.paint(g);
                        int w = image.getWidth() / 4;
                        assertEquals(0xff0c2238, image.getRGB(1, 1));
                        assertEquals(0xffffffff, image.getRGB(w, 0));
                        terminal.write("\r\n\033[7m ");
                        view.paint(g);
                        assertEquals(0xff0c2238, image.getRGB(1, 1));
                        assertEquals(0xff101010, image.getRGB(w, 0));
                        assertEquals(0xffffffff, image.getRGB(1, image.getHeight() / 2 + 1));
                    } finally {
                        g.dispose();
                    }
                }
                assertFalse(terminal.isClosed());
            }
        });
    }

    @Test void blinkHidesOnlyAnUnmovedBlinkingCursor() {
        var image = new BufferedImage(100, 40, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try (var terminal = GhosttyTerminal.create(4, 1); var state = terminal.createRenderState()) {
            terminal.setDefaultColors(0xffffff, 0x101010);
            var renderer = new TerminalRenderer(state, g.getFontMetrics());
            terminal.write("\033[1 q"); // blinking block
            renderer.paint(g);
            assertTrue(state.cursor().blinking());
            assertEquals(0xffffffff, image.getRGB(0, 0));
            var hidden = state.cursor();
            renderer.paint(g, hidden);
            assertEquals(0xff101010, image.getRGB(0, 0));
            terminal.write("\033[C");
            renderer.paint(g, hidden);
            assertEquals(0xffffffff, image.getRGB(renderer.width, 0));
            terminal.write("\033[2 q"); // steady block
            renderer.paint(g);
            assertFalse(state.cursor().blinking());
            renderer.paint(g, state.cursor());
            assertEquals(0xffffffff, image.getRGB(renderer.width, 0));
        } finally {
            g.dispose();
        }
    }

    @Test void physicalCellsFollowMonitorScaleButPassiveViewsNeverResizeTheSession() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var bytes = new ByteArrayOutputStream();
            var sizes = new java.util.ArrayList<TerminalSize>();
            try (var t = GhosttyTerminal.create(12, 4);
                 var view = new TerminalView(t, bytes::writeBytes, sizes::add);
                 var passive = new TerminalView(t, bytes::writeBytes)) {
                t.effects().onWritePty(bytes::writeBytes);
                view.setSize(view.getPreferredSize());
                view.fit(1, 1);
                var logical = sizes.getFirst();
                view.fit(2, 2);
                view.fit(2, 2);
                assertEquals(2, sizes.size());
                int w = logical.cellWidthPx(), h = logical.cellHeightPx();
                assertEquals(new TerminalSize(12, 4, 2*w, 2*h), sizes.getLast());
                passive.setSize(5*w, 2*h);
                passive.doLayout();
                var g = new BufferedImage(5*w, 2*h, BufferedImage.TYPE_INT_RGB).createGraphics();
                try { passive.paint(g); } finally { g.dispose(); }
                t.write("\033[?1003h\033[?1006h\033[?1016h\033[16t\033[14t");
                passive.dispatchEvent(new MouseEvent(passive, MouseEvent.MOUSE_MOVED, 0, 0, 7, 9, 0, false));
                assertEquals("\033[6;" + 2*h + ";" + 2*w + "t\033[4;" + 8*h + ";" + 24*w + "t\033[<35;14;18M", bytes.toString());
                view.fit(1.25, 1.5);
                assertEquals(TerminalSize.scaled(12, 4, w, h, 1.25, 1.5), sizes.getLast());
            }
        });
    }

    @Test void resizesAndEncodesKeysUsingTerminalModes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var bytes = new ByteArrayOutputStream();
            var sizes = new java.util.ArrayList<TerminalSize>();
            try (var terminal = GhosttyTerminal.create(80, 24);
                 var view = new TerminalView(terminal, bytes::writeBytes, sizes::add)) {
                view.setSize(view.getPreferredSize().width / 2, view.getPreferredSize().height / 2);
                view.doLayout();
                assertEquals(40, sizes.getFirst().columns());
                assertEquals(12, sizes.getFirst().rows());
                assertEquals(40, terminal.columns());
                assertEquals(12, terminal.rows());
                terminal.write("\033[?1h");
                view.processKeyEvent(new KeyEvent(view, KEY_TYPED, 0, 0, VK_UNDEFINED, 'ø'));
                view.processKeyEvent(new KeyEvent(view, KEY_PRESSED, 0, 0, VK_UP, CHAR_UNDEFINED));
                view.processKeyEvent(new KeyEvent(view, KEY_PRESSED, 0, CTRL_DOWN_MASK, VK_C, '\3'));
                view.processKeyEvent(new KeyEvent(view, KEY_PRESSED, 0, 0, VK_ENTER, '\n'));
                view.processKeyEvent(new KeyEvent(view, KEY_TYPED, 0, 0, VK_UNDEFINED, '\n'));
                assertEquals("ø\033OA\3\r", bytes.toString(StandardCharsets.UTF_8));
            }
        });
    }
}
