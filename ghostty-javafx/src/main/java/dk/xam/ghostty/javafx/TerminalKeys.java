package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.TerminalInput;
import dk.xam.ghostty.vt.TerminalInput.Key;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import java.nio.charset.StandardCharsets;

/** Basic shell keyboard input. Leave platform shortcuts and clipboard policy to the host. */
public final class TerminalKeys {
    private TerminalKeys() {}

    public static byte[] encode(TerminalInput input, KeyEvent event) {
        if (event.isMetaDown()) return null;
        if (event.getEventType() == KeyEvent.KEY_TYPED) {
            String text = event.getCharacter();
            if (event.isControlDown() || text.isEmpty() || Character.isISOControl(text.charAt(0))) return null;
            return text.getBytes(StandardCharsets.UTF_8);
        }
        if (event.getEventType() != KeyEvent.KEY_PRESSED) return null;
        int mods = (event.isShiftDown() ? TerminalInput.SHIFT : 0)
                | (event.isAltDown() ? TerminalInput.ALT : 0)
                | (event.isControlDown() ? TerminalInput.CTRL : 0);
        var code = event.getCode();
        if (event.isControlDown() && code.getCode() >= KeyCode.A.getCode() && code.getCode() <= KeyCode.Z.getCode())
            return input.encodeKey(TerminalInput.letter((char) ('a' + code.getCode() - KeyCode.A.getCode()), mods));
        Key key = switch (code) {
            case UP -> Key.ARROW_UP;
            case DOWN -> Key.ARROW_DOWN;
            case LEFT -> Key.ARROW_LEFT;
            case RIGHT -> Key.ARROW_RIGHT;
            case BACK_SPACE -> Key.BACKSPACE;
            case ENTER, TAB, ESCAPE, HOME, END, DELETE, INSERT, PAGE_UP, PAGE_DOWN,
                    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12,
                    F13, F14, F15, F16, F17, F18, F19, F20, F21, F22, F23, F24 -> Key.valueOf(code.name());
            default -> null;
        };
        return key == null ? null : input.encodeKey(key.press(mods));
    }
}
