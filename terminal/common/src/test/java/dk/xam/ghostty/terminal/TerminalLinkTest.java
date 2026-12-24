package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.TerminalInput;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalLinkTest {
    @Test void wrappedGraphemesHaveInclusiveBoundsAndPreserveTheClickedCell() {
        try (var t = GhosttyTerminal.create(6, 3); var state = t.createRenderState()) {
            t.write("--\033]8;;app:x\007abcde\u0301界\033]8;;app:y\007z\033]8;;\007");
            state.update();
            assertEquals(new TerminalLink("abcde\u0301界", "app:x", 2, 1, TerminalInput.CTRL, false, 2, 0, 2, 1),
                    TerminalLink.at(state, 2, 1, TerminalInput.CTRL));
            assertEquals("z", TerminalLink.at(state, 3, 1, 0).label());
            assertNull(TerminalLink.at(state, 2, 1, 0, (x, y) -> x < 2));
            assertNull(TerminalLink.at(state, -1, 0, 0));
            assertNull(TerminalLink.at(state, 6, 0, 0));
            t.write("\033[H");
            assertNull(TerminalLink.at(state, 2, 1, 0));
        }
    }

    @Test void longRunsAreBoundedAndHiddenTextIsNotAnActivationSurface() {
        try (var t = GhosttyTerminal.create(80, 8); var state = t.createRenderState()) {
            t.write("\033]8;;raw\007\033[8mX\033[28m" + "a".repeat(600) + "\033]8;;\007");
            state.update();
            assertNull(TerminalLink.at(state, 0, 0, 0));
            var hit = TerminalLink.at(state, 60, 3, 0);
            assertTrue(hit.truncated());
            assertEquals("a".repeat(513), hit.label());
        }
    }
}
