package dk.xam.ghostty.swing;

import dk.xam.ghostty.terminal.TerminalLink;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalInput;
import org.junit.jupiter.api.Test;

import javax.swing.SwingUtilities;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;

import static java.awt.event.MouseEvent.*;
import static org.junit.jupiter.api.Assertions.*;

class TerminalLinkTest {
    @Test void onlyLocalSingleClicksActivateAndDraggingStillSelects() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var links = new ArrayList<TerminalLink>();
            try (var t = GhosttyTerminal.create(12, 3); var view = new TerminalView(t, _ -> {}, (c, r) -> {})) {
                view.setSize(view.getPreferredSize());
                view.doLayout();
                t.write("\033[?1000h\033]8;;app:1\007label\033]8;;\007");
                var g = new BufferedImage(view.getWidth(), view.getHeight(), BufferedImage.TYPE_INT_RGB).createGraphics();
                try { view.paint(g); } finally { g.dispose(); }
                view.setOnLink(links::add);
                mouse(view, MOUSE_PRESSED, 0, 0);
                mouse(view, MOUSE_RELEASED, 0, 0);
                mouse(view, MOUSE_PRESSED, 0, SHIFT_DOWN_MASK);
                mouse(view, MOUSE_DRAGGED, 4, SHIFT_DOWN_MASK);
                mouse(view, MOUSE_RELEASED, 4, SHIFT_DOWN_MASK);
                assertEquals("label", t.selection().text());
                assertTrue(links.isEmpty());
                mouse(view, MOUSE_PRESSED, 1, SHIFT_DOWN_MASK);
                mouse(view, MOUSE_RELEASED, 1, 0);
                assertEquals(new TerminalLink("label", "app:1", 1, 0, TerminalInput.SHIFT, false, 0, 0, 4, 0),
                        links.getFirst());
                mouse(view, MOUSE_PRESSED, 1, SHIFT_DOWN_MASK);
                t.write("!");
                mouse(view, MOUSE_RELEASED, 1, 0);
                assertEquals(1, links.size());
            }
        });
    }

    private static void mouse(TerminalView view, int type, int col, int mods) {
        boolean drag = type == MOUSE_DRAGGED;
        view.dispatchEvent(new MouseEvent(view, type, 0, mods | (drag ? BUTTON1_DOWN_MASK : 0),
                col * (view.getWidth() / 12) + 1, 1, 1, false, drag ? NOBUTTON : BUTTON1));
    }
}
