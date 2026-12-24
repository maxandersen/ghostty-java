package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.TerminalInput;
import dk.xam.ghostty.vt.TerminalInput.Key;
import dk.xam.ghostty.vt.TerminalInput.KeyAction;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.EnumMap;

import static dk.xam.ghostty.vt.TerminalInput.ALT;
import static dk.xam.ghostty.vt.TerminalInput.CTRL;
import static dk.xam.ghostty.vt.TerminalInput.SHIFT;
import static dk.xam.ghostty.vt.TerminalInput.printable;

/** One keyboard per view. Feed all three key event types and reset when focus leaves the view. */
public final class TerminalKeys {
    private final TerminalInput input;
    private final boolean altAsMeta;
    private final EnumMap<KeyCode, TerminalInput.KeyEvent> down = new EnumMap<>(KeyCode.class);
    private record Pending(KeyCode code, TerminalInput.KeyEvent key) {}
    private Pending pending;
    private boolean suppressTyped;

    public TerminalKeys(TerminalInput input) {
        this(input, !System.getProperty("os.name").startsWith("Mac"));
    }

    /** Set altAsMeta to send terminal Alt chords instead of macOS Option layout text. */
    public TerminalKeys(TerminalInput input, boolean altAsMeta) {
        this.input = input;
        this.altAsMeta = altAsMeta;
    }

    public void reset() {
        down.clear();
        pending = null;
        suppressTyped = false;
    }

    /** Encode an isolated event. Use an instance for repeat, release and layout-aware text. */
    public static byte[] encode(TerminalInput input, KeyEvent event) {
        return new TerminalKeys(input).encode(event);
    }

    /** Returns null for a host shortcut or pending text; never consumes the JavaFX event. */
    public byte[] encode(KeyEvent event) {
        var code = event.getCode();
        int mods = (event.isShiftDown() ? SHIFT : 0) | (event.isAltDown() ? ALT : 0)
                | (event.isControlDown() ? CTRL : 0);
        if (event.getEventType() == KeyEvent.KEY_RELEASED) {
            if (pending != null && pending.code() == code) pending = null;
            suppressTyped = false;
            var key = down.remove(code);
            if (key == null || event.isConsumed()) return null;
            return input.encodeKey(new TerminalInput.KeyEvent(key.key(), KeyAction.RELEASE, mods, null,
                    key.unshiftedCodePoint()));
        }
        if (event.isConsumed() || event.isMetaDown()) {
            pending = null;
            suppressTyped = true;
            return null;
        }
        // Ctrl+Alt can be AltGr; wait for its layout text instead of sending a shortcut.
        boolean shortcut = !(event.isControlDown() && event.isAltDown())
                && (event.isControlDown() || event.isAltDown() && altAsMeta);
        if (event.getEventType() == KeyEvent.KEY_TYPED) {
            if (pending == null && shortcut) return null;
            return typed(event.getCharacter());
        }
        if (event.getEventType() != KeyEvent.KEY_PRESSED) return null;

        pending = null;
        suppressTyped = false;
        int base = printableBase(code);
        var key = base == 0 ? special(code, mods) : printable(base, mods);
        if (key == null) return null;
        if (down.containsKey(code)) {
            key = new TerminalInput.KeyEvent(key.key(), KeyAction.REPEAT, mods, null, key.unshiftedCodePoint());
        }
        if (base != 0 && !shortcut) {
            // KEY_PRESSED has a key identity; only KEY_TYPED has layout-correct text.
            pending = new Pending(code, key);
            return null;
        }
        if (base != 0) {
            key = new TerminalInput.KeyEvent(key.key(), key.action(), mods, Character.toString(base), base);
        }
        var bytes = input.encodeKey(key);
        if (bytes.length > 0) {
            down.put(code, key);
            suppressTyped = true;
        }
        return bytes;
    }

    private byte[] typed(String text) {
        var source = pending;
        pending = null;
        if (suppressTyped || text.isEmpty() || Character.isISOControl(text.charAt(0))) return null;
        var key = source == null ? printable(0, 0) : source.key();
        // AltGr can appear as Ctrl+Alt. Legacy encoders still interpret Ctrl as a
        // control chord even when marked consumed, so pass only the layout's Shift.
        int layout = key.mods() & SHIFT;
        var typed = new TerminalInput.KeyEvent(key.key(), key.action(), layout, text, key.unshiftedCodePoint());
        var bytes = input.encodeKey(typed, layout);
        // Only a protocol escape has a matching release. Plain text must stay plain
        // even with Kitty event reporting enabled without report-all-keys.
        if (source != null && bytes.length > 0 && bytes[0] == 0x1b) down.put(source.code(), typed);
        return bytes;
    }

    private static int printableBase(KeyCode code) {
        return switch (code) {
            case SPACE -> ' ';
            case SLASH -> '/';
            case MINUS -> '-';
            case EQUALS -> '=';
            case SEMICOLON -> ';';
            case COMMA -> ',';
            case PERIOD -> '.';
            case BACK_QUOTE -> '`';
            case QUOTE -> '\'';
            case OPEN_BRACKET -> '[';
            case CLOSE_BRACKET -> ']';
            case BACK_SLASH -> '\\';
            default -> code.getName().length() == 1 ? Character.toLowerCase(code.getName().charAt(0)) : 0;
        };
    }

    private static TerminalInput.KeyEvent special(KeyCode code, int mods) {
        Key key = switch (code) {
            case SHIFT -> Key.SHIFT_LEFT;
            case CONTROL -> Key.CONTROL_LEFT;
            case ALT -> Key.ALT_LEFT;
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
        return key == null ? null : key.press(mods);
    }
}
