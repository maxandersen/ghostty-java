package dk.xam.ghostty.javafx;

import dk.xam.ghostty.terminal.TerminalLink;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalInput;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class TerminalLinksTest {
    @Test void activationUsesTheClickedCellNotTheFirstHitOnTheSpan() {
        try (var t = GhosttyTerminal.create(10, 4); var state = t.createRenderState()) {
            t.write("\033]8;;custom:x\007界go\033]8;;\007");
            state.update();
            var links = new TerminalLinks(null, state);
            var events = new ArrayList<TerminalLink>();
            links.setOnLink(events::add);
            assertEquals(3, links.at(0, 0).endColumn());
            var hit = links.at(1, 0);
            assertTrue(hit.activate(TerminalInput.ALT));
            assertEquals(new TerminalLink("界go", "custom:x", 1, 0, TerminalInput.ALT, false, 0, 0, 3, 0),
                    events.getFirst());
            links.setOnHyperlink(target -> assertEquals("custom:x", target));
            assertFalse(hit.activate());
            var legacy = links.at(1, 0);
            assertSame(legacy, links.at(3, 0));
            assertTrue(legacy.activate());
            t.write("!");
            assertFalse(legacy.activate());
            assertEquals(1, events.size());
        }
    }
}
