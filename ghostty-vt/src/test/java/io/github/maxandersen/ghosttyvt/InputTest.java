package io.github.maxandersen.ghosttyvt;

import io.github.maxandersen.ghosttyvt.TerminalInput.KeyEvent;
import io.github.maxandersen.ghosttyvt.TerminalInput.MouseAction;
import io.github.maxandersen.ghosttyvt.TerminalInput.MouseEvent;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyVt.GHOSTTY_KEY_A;
import static io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyVt.GHOSTTY_KEY_ARROW_UP;
import static io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyVt.GHOSTTY_KEY_C;
import static org.junit.jupiter.api.Assertions.*;

class InputTest {

    static String s(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    @Test
    void keysFollowTerminalModes() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            TerminalInput in = t.input();
            assertEquals("\u0003", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_C(), TerminalInput.CTRL, null, 'c'))));
            assertEquals("a", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_A(), 0, "a", 'a'))));
            assertEquals("\u001b[A", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_ARROW_UP(), 0, null, 0))));
            t.write("\u001b[?1h"); // DECCKM application cursor keys
            assertEquals("\u001bOA", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_ARROW_UP(), 0, null, 0))));
            t.write("\u001b[>1u"); // kitty keyboard: disambiguate
            assertEquals("\u001b[99;5u", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_C(), TerminalInput.CTRL, null, 'c'))));
            assertEquals(0, in.encodeKey(new KeyEvent(GHOSTTY_KEY_A(), TerminalInput.KeyAction.RELEASE, 0, null, 'a')).length);
        }
    }

    @Test
    void mouseNeedsTrackingMode() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            TerminalInput in = t.input();
            in.setMouseGeometry(800, 480, 10, 20);
            MouseEvent press = new MouseEvent(MouseAction.PRESS, 1, 0, 15f, 25f);
            assertEquals(0, in.encodeMouse(press).length);
            t.write("\u001b[?1000h\u001b[?1006h");
            assertTrue(t.mouseTracking());
            assertEquals("\u001b[<0;2;2M", s(in.encodeMouse(press)));
            assertEquals("\u001b[<0;2;2m", s(in.encodeMouse(new MouseEvent(MouseAction.RELEASE, 1, 0, 15f, 25f))));
        }
    }

    @Test
    void focusAndPaste() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            TerminalInput in = t.input();
            assertEquals(0, in.encodeFocus(true).length);
            t.write("\u001b[?1004h");
            assertEquals("\u001b[I", s(in.encodeFocus(true)));
            assertEquals("\u001b[O", s(in.encodeFocus(false)));

            assertEquals("hi", s(in.encodePaste("hi")));
            t.write("\u001b[?2004h");
            assertEquals("\u001b[200~hi\u001b[201~", s(in.encodePaste("hi")));
            assertTrue(TerminalInput.isPasteSafe("hello"));
            assertFalse(TerminalInput.isPasteSafe("rm -rf /\n"));
        }
    }

    @Test
    void inputClosedWithTerminal() {
        GhosttyTerminal t = GhosttyTerminal.create(10, 5);
        TerminalInput in = t.input();
        t.close();
        assertThrows(IllegalStateException.class, () -> in.encodeKey(KeyEvent.press(GHOSTTY_KEY_A(), 0, "a", 'a')));
    }
}
