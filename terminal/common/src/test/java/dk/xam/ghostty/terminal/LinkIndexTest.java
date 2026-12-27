package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalInput;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class LinkIndexTest {
    @Test void visibleMatchesAreLazyClippedAndRecheckedOnRelease() {
        try (var t = GhosttyTerminal.create(16, 4); var state = t.createRenderState()) {
            var opened = new ArrayList<String>();
            var resolved = new ArrayList<String>();
            var links = new LinkIndex(state);
            links.setOnHyperlink(opened::add);
            links.addMatcher(LinkIndex.URL, m -> opened.add(m.group()));
            links.addMatcher(java.util.regex.Pattern.compile("#(\\d+)"), m -> {
                resolved.add(m.group());
                return "issue:" + m.group(1);
            }, m -> opened.add(m.group()));
            t.write("界 https://example.org\r\n\033]8;;app:x\007#17\033]8;;\007 #42");
            state.update();
            var hits = links.visible();
            assertEquals(3, hits.size());
            assertTrue(resolved.isEmpty());
            assertTrue(opened.isEmpty());
            assertEquals(3, hits.getFirst().startColumn());
            assertEquals(1, hits.getFirst().endRow());
            assertEquals("app:x", hits.get(1).target());
            assertEquals("issue:42", hits.getLast().target());
            var clipped = new LinkIndex(state, (x, y) -> x < 8);
            clipped.addMatcher(LinkIndex.URL, _ -> fail());
            assertTrue(clipped.visible().isEmpty());
            var press = links.press(4, 2, 0);
            t.write("\r\033[K    #99");
            state.update();
            links.invalidate();
            assertFalse(press.release(4, 2));
            assertFalse(hits.getLast().activate());
            assertTrue(opened.isEmpty());
        }
    }

    @Test void activationUsesTheClickedCellNotTheFirstHitOnTheSpan() {
        try (var t = GhosttyTerminal.create(10, 4); var state = t.createRenderState()) {
            t.write("\033]8;;custom:x\007界go\033]8;;\007");
            state.update();
            var links = new LinkIndex(state);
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
