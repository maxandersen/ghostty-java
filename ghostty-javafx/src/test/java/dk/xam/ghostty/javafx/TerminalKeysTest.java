package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.GhosttyTerminal;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class TerminalKeysTest {
    private static KeyEvent press(KeyCode key, boolean shift, boolean ctrl, boolean alt, boolean meta) {
        return new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, shift, ctrl, alt, meta);
    }

    private static KeyEvent typed(String text) {
        return new KeyEvent(KeyEvent.KEY_TYPED, text, "", KeyCode.UNDEFINED, false, false, false, false);
    }

    private static KeyEvent release(KeyCode key) {
        return new KeyEvent(KeyEvent.KEY_RELEASED, "", "", key, false, false, false, false);
    }

    private static String send(TerminalKeys keys, KeyEvent... events) {
        var bytes = new java.io.ByteArrayOutputStream();
        for (var event : events) {
            var encoded = keys.encode(event);
            if (encoded != null) bytes.writeBytes(encoded);
        }
        return bytes.toString(UTF_8);
    }

    @Test void shellAndApplicationModesDoNotDuplicateTypedEvents() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var keys = new TerminalKeys(terminal.input());
            assertEquals("\003", send(keys, press(KeyCode.C, false, true, false, false), typed("\003"), release(KeyCode.C)));
            assertEquals("\037", send(keys, press(KeyCode.SLASH, false, true, false, false), release(KeyCode.SLASH)));
            assertEquals("\033[Z", send(keys, press(KeyCode.TAB, true, false, false, false), typed("\t"), release(KeyCode.TAB)));
            var up = press(KeyCode.UP, false, false, false, false);
            assertEquals("\033[A", send(keys, up, release(KeyCode.UP)));
            terminal.write("\033[?1h");
            assertEquals("\033OA", send(keys, up, release(KeyCode.UP)));
        }
    }

    @Test void kittyReportsPressRepeatAndReleaseOnlyWhenRequested() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var keys = new TerminalKeys(terminal.input());
            var a = press(KeyCode.A, false, false, false, false);
            terminal.write("\033[>11u");
            assertEquals("\033[97u\033[97;1:2u\033[97;1:3u",
                    send(keys, a, typed("a"), a, typed("a"), release(KeyCode.A)));
            terminal.write("\033[<u");
            assertEquals("aa", send(keys, a, typed("a"), a, typed("a"), release(KeyCode.A)));
        }
    }

    @Test void optionAndAltGrLayoutTextAreNotShortcuts() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var layout = new TerminalKeys(terminal.input(), false);
            var altC = press(KeyCode.C, false, false, true, false);
            assertEquals("ç", send(layout, altC, typed("ç"), release(KeyCode.C)));
            assertEquals("@", send(layout, press(KeyCode.Q, false, true, true, false), typed("@"), release(KeyCode.Q)));
            assertEquals("Æ", send(layout, press(KeyCode.QUOTE, true, false, false, false), typed("Æ"), release(KeyCode.QUOTE)));
            assertEquals("界", send(layout, typed("界")));
            var alt = new TerminalKeys(terminal.input(), true);
            assertEquals("\033c", send(alt, altC, typed("ç"), release(KeyCode.C)));
        }
    }

    @Test void kittyDisambiguationDoesNotTurnShiftedTextIntoAShortcut() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var keys = new TerminalKeys(terminal.input());
            terminal.write("\033[>3u");
            assertEquals("A", send(keys, press(KeyCode.A, true, false, false, false), typed("A"), release(KeyCode.A)));
            assertEquals("a", send(keys, press(KeyCode.A, false, false, false, false), typed("a"), release(KeyCode.A)));
        }
    }

    @Test void loseFocusBetweenPressAndRelease() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var keys = new TerminalKeys(terminal.input());
            var c = press(KeyCode.C, false, true, false, false);
            terminal.write("\033[>11u");
            assertEquals("\033[99;5u", send(keys, c, typed("c")));
            keys.reset();
            assertEquals("", send(keys, release(KeyCode.C)));
            assertEquals("\033[99;5u", send(keys, c));
        }
    }

    @Test void hostShortcutsAndDeadKeysLeaveNoOrphanReleases() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var keys = new TerminalKeys(terminal.input());
            terminal.write("\033[>11u");
            var intercepted = press(KeyCode.F1, false, false, false, false);
            intercepted.consume();
            assertEquals("", send(keys, intercepted, release(KeyCode.F1)));
            assertEquals("", send(keys, press(KeyCode.V, false, false, false, true), typed("v"), release(KeyCode.V)));
            assertEquals("", send(keys, press(KeyCode.QUOTE, false, false, false, false), release(KeyCode.QUOTE)));
            var up = press(KeyCode.UP, false, false, false, false);
            assertEquals("\033[1;1:1A\033[1;1:2A\033[1;1:3A", send(keys, up, up, release(KeyCode.UP)));
        }
    }

    @Test void piEditorReceivesOneShortcutAndNoExtraText() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            terminal.write("\033[>7u");
            var keys = new TerminalKeys(terminal.input(), false);
            var view = new javafx.scene.Group();
            var out = new java.io.ByteArrayOutputStream();
            view.addEventHandler(KeyEvent.ANY, event -> {
                var bytes = keys.encode(event);
                if (bytes != null && bytes.length != 0) {
                    out.writeBytes(bytes);
                    event.consume();
                }
            });
            view.fireEvent(press(KeyCode.U, false, true, false, false));
            view.fireEvent(typed("u"));
            view.fireEvent(new KeyEvent(KeyEvent.KEY_RELEASED, "", "", KeyCode.U, false, true, false, false));
            view.fireEvent(press(KeyCode.C, false, false, true, false));
            view.fireEvent(typed("ç"));
            view.fireEvent(release(KeyCode.C));
            assertEquals("\033[117;5u\033[117;5:3uç", out.toString(UTF_8));
        }
    }

    @Test void isolatedControlTextDoesNotResendThePress() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var text = new KeyEvent(KeyEvent.KEY_TYPED, "c", "", KeyCode.UNDEFINED, false, true, false, false);
            assertNull(TerminalKeys.encode(terminal.input(), text));
        }
    }

    @Test void functionKeysUseTheTerminalEncoder() {
        try (var terminal = GhosttyTerminal.create(80, 24)) {
            var input = terminal.input();
            assertArrayEquals("\033OP".getBytes(UTF_8),
                    TerminalKeys.encode(input, press(KeyCode.F1, false, false, false, false)));
            assertArrayEquals("\033[15;5~".getBytes(UTF_8),
                    TerminalKeys.encode(input, press(KeyCode.F5, false, true, false, false)));
            assertArrayEquals("\033[24~".getBytes(UTF_8),
                    TerminalKeys.encode(input, press(KeyCode.F12, false, false, false, false)));
            assertNull(TerminalKeys.encode(input, press(KeyCode.F1, false, false, false, true)));
        }
    }
}
