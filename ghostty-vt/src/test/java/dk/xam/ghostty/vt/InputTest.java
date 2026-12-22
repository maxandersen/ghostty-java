package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.TerminalInput.KeyEvent;
import dk.xam.ghostty.vt.TerminalInput.MouseAction;
import dk.xam.ghostty.vt.TerminalInput.MouseEvent;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.GHOSTTY_KEY_A;
import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.GHOSTTY_KEY_ARROW_UP;
import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.GHOSTTY_KEY_C;
import static org.junit.jupiter.api.Assertions.*;

class InputTest {

    static String s(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    @Test
    void keysFollowTerminalModes() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            TerminalInput in = t.input();
            assertEquals("\u0003", s(in.encodeKey(TerminalInput.letter('c', TerminalInput.CTRL))));
            assertEquals("a", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_A(), 0, "a", 'a'))));
            assertEquals("\u001b[A", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_ARROW_UP(), 0, null, 0))));
            t.write("\u001b[?1h"); // DECCKM application cursor keys
            assertEquals("\u001bOA", s(in.encodeKey(TerminalInput.Key.ARROW_UP.press(0))));
            t.write("\u001b[>1u"); // kitty keyboard: disambiguate
            assertEquals("\u001b[99;5u", s(in.encodeKey(KeyEvent.press(GHOSTTY_KEY_C(), TerminalInput.CTRL, null, 'c'))));
            assertEquals(0, in.encodeKey(new KeyEvent(GHOSTTY_KEY_A(), TerminalInput.KeyAction.RELEASE, 0, null, 'a')).length);
        }
    }

    @Test
    void layoutModifiersApplyOnlyToTheCurrentKey() {
        try (var t = GhosttyTerminal.create(80, 24)) {
            var in = t.input();
            int altGr = TerminalInput.CTRL | TerminalInput.ALT;
            var key = KeyEvent.press(GHOSTTY_KEY_C(), altGr, "©", 'c');
            t.write("\033[>1u");
            assertEquals("©", s(in.encodeKey(key, altGr)));
            assertEquals("\033[99;7u", s(in.encodeKey(key)));
        }
    }

    @Test
    void optionAsAltPrefixesTextOnlyInLegacyMode() {
        try (var t = GhosttyTerminal.create(80, 24)) {
            var in = t.input();
            var key = KeyEvent.press(GHOSTTY_KEY_C(), TerminalInput.ALT, "c", 'c');
            assertEquals("\033c", s(in.encodeKey(key)));
            var layout = KeyEvent.press(GHOSTTY_KEY_C(), TerminalInput.ALT, "ç", 'c');
            assertEquals("ç", s(in.encodeKey(layout, TerminalInput.ALT)));
            t.write("\033[>1u");
            assertEquals("\033[99;3u", s(in.encodeKey(key)));
        }
    }

    @Test
    void dragTrackingDistinguishesHeldButtonFromHover() {
        try (var t = GhosttyTerminal.create(80, 24)) {
            var in = t.input();
            assertThrows(IllegalArgumentException.class, () -> in.setMouseGeometry(800, 480, 0, 20));
            in.setMouseGeometry(800, 480, 10, 20);
            t.write("\033[?1002h\033[?1006h");
            var hover = new MouseEvent(MouseAction.MOTION, 0, 0, 35, 25);
            assertEquals("", s(in.encodeMouse(hover)));
            assertEquals("\033[<0;2;2M", s(in.encodeMouse(new MouseEvent(MouseAction.PRESS, 1, 0, 15, 25))));
            assertEquals("\033[<32;3;2M", s(in.encodeMouse(new MouseEvent(MouseAction.MOTION, 1, 0, 25, 25))));
            assertEquals("\033[<0;3;2m", s(in.encodeMouse(new MouseEvent(MouseAction.RELEASE, 1, 0, 25, 25))));
            assertEquals("", s(in.encodeMouse(hover)));
            t.write("\033[?1003h");
            assertEquals("\033[<35;4;2M", s(in.encodeMouse(hover)));
            t.write("\033[?1016h");
            assertEquals("\033[<35;35;25M", s(in.encodeMouse(hover)));
            assertEquals("\033[<35;36;25M", s(in.encodeMouse(new MouseEvent(MouseAction.MOTION, 0, 0, 36, 25))));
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
    void pasteConfirmationPrecedesEncodingAndUsesTheCurrentMode() {
        try (var t = GhosttyTerminal.create(80, 24)) {
            var input = t.input();
            assertEquals("hello", s(input.encodePaste("hello", _ -> fail("safe text prompted"))));
            String commands = "one\ntwo";
            assertEquals(0, input.encodePaste(commands, _ -> false).length);
            assertEquals("\033[200~one\ntwo\033[201~", s(input.encodePaste(commands, text -> {
                assertEquals(commands, text);
                t.write("\033[?2004h");
                return true;
            })));
            assertEquals(0, input.encodePaste(commands, _ -> false).length);
            assertEquals(0, input.encodePaste("", _ -> true).length);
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
