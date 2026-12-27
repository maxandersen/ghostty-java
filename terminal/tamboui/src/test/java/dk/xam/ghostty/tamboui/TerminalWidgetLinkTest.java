package dk.xam.ghostty.tamboui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import dk.xam.ghostty.terminal.TerminalLink;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalInput;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class TerminalWidgetLinkTest {
    @Test void revealedLinksStillAllowDragSelection() {
        var opened = new ArrayList<String>();
        try (var t = GhosttyTerminal.create(16, 3); var view = new TerminalWidget(t)) {
            var buffer = Buffer.empty(Rect.of(16, 3));
            t.write("https://x");
            view.links().addMatcher(dk.xam.ghostty.terminal.LinkIndex.URL, m -> opened.add(m.group()));
            view.revealLinks(true).render(buffer.area(), buffer);
            var style = buffer.get(0, 0).style();
            assertEquals(style.underlined(), style);
            view.handle(MouseEvent.press(MouseButton.LEFT, 0, 0), _ -> fail());
            view.handle(MouseEvent.drag(MouseButton.LEFT, 4, 0), _ -> fail());
            view.handle(MouseEvent.release(MouseButton.LEFT, 4, 0), _ -> fail());
            assertEquals("https", t.selection().text());
            assertTrue(opened.isEmpty());
            view.handle(MouseEvent.press(MouseButton.LEFT, 2, 0), _ -> fail());
            view.revealLinks(false).render(buffer.area(), buffer);
            assertNotEquals(style, buffer.get(0, 0).style());
            view.handle(MouseEvent.release(MouseButton.LEFT, 2, 0), _ -> fail());
            assertEquals(java.util.List.of("https://x"), opened);
        }
    }

    @Test void sharedCallbackSeesClippedViewportAndShiftOverride() {
        var links = new ArrayList<TerminalLink>();
        try (var t = GhosttyTerminal.create(10, 3); var view = new TerminalWidget(t).onTerminalLink(links::add)) {
            t.write("\033[?1000h\033]8;;app:1\007label\033]8;;\007");
            view.render(new Rect(2, 1, 3, 2), Buffer.empty(Rect.of(10, 3)));
            var click = new MouseEvent(MouseEventKind.PRESS, MouseButton.LEFT, 3, 1, KeyModifiers.SHIFT);
            assertTrue(view.handle(click, _ -> fail()));
            assertTrue(links.isEmpty());
            assertTrue(view.handle(MouseEvent.release(MouseButton.LEFT, 3, 1), _ -> fail()));
            assertEquals(new TerminalLink("lab", "app:1", 1, 0, TerminalInput.SHIFT, true, 0, 0, 2, 0),
                    links.getFirst());
            view.onTerminalLink(null);
            assertFalse(view.handleLink(click));
        }
    }
}
