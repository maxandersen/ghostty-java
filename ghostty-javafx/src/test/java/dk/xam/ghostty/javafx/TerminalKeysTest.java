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
