package dk.xam.ghostty.tamboui;

import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.tui.event.MouseEvent;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.TerminalInput;
import dk.xam.ghostty.vt.TerminalInput.Key;
import dk.xam.ghostty.vt.TerminalInput.KeyAction;
import dk.xam.ghostty.vt.TerminalInput.MouseAction;

final class TerminalEvents {
    private TerminalEvents() {}

    static byte[] key(TerminalInput input, KeyEvent event) {
        int mods = modifiers(event.modifiers());
        var key = switch (event.code()) {
            case UP, KP_UP -> Key.ARROW_UP.press(mods);
            case DOWN, KP_DOWN -> Key.ARROW_DOWN.press(mods);
            case LEFT, KP_LEFT -> Key.ARROW_LEFT.press(mods);
            case RIGHT, KP_RIGHT -> Key.ARROW_RIGHT.press(mods);
            case KP_ENTER -> Key.ENTER.press(mods);
            case ENTER, ESCAPE, BACKSPACE, TAB, DELETE, INSERT, HOME, END, PAGE_UP, PAGE_DOWN,
                 F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12,
                 F13, F14, F15, F16, F17, F18, F19, F20, F21, F22, F23, F24 -> Key.valueOf(event.code().name()).press(mods);
            case CHAR -> TerminalInput.printable(Character.toLowerCase(event.keyCodePoint()), mods);
            default -> event.codePoint() == 0 ? null : TerminalInput.printable(event.codePoint(), mods);
        };
        if (key == null) return null;
        KeyAction action = switch (event.kind()) {
            case PRESS -> KeyAction.PRESS;
            case REPEAT -> KeyAction.REPEAT;
            case RELEASE -> KeyAction.RELEASE;
        };
        String text = event.isRelease() ? "" : event.text();
        int consumed = text.isEmpty() ? 0 : mods & TerminalInput.SHIFT;
        return input.encodeKey(new TerminalInput.KeyEvent(key.key(), action, mods, text, key.unshiftedCodePoint()), consumed);
    }

    static byte[] mouse(RenderState state, MouseEvent event, int x, int y) {
        var terminal = state.terminal();
        int cols = state.columns(), rows = state.rows();
        if (x >= cols || y >= rows) return null;
        if (!terminal.mouseTracking() || event.modifiers().shift()) {
            int delta = switch (event.kind()) {
                case SCROLL_UP -> -3;
                case SCROLL_DOWN -> 3;
                default -> 0;
            };
            if (delta == 0) return null;
            terminal.scrollback().scrollBy(delta);
            return new byte[0];
        }
        MouseAction action = switch (event.kind()) {
            case RELEASE -> MouseAction.RELEASE;
            case DRAG, MOVE -> MouseAction.MOTION;
            default -> MouseAction.PRESS;
        };
        int button = switch (event.kind()) {
            case SCROLL_UP -> 4;
            case SCROLL_DOWN -> 5;
            case SCROLL_LEFT -> 6;
            case SCROLL_RIGHT -> 7;
            default -> switch (event.button()) {
                case LEFT -> 1;
                case RIGHT -> 2;
                case MIDDLE -> 3;
                case NONE -> 0;
            };
        };
        // Keep CSI 16 t replies consistent with the grid used for Kitty images.
        int cw = Math.max(1, state.cellWidthPx()), ch = Math.max(1, state.cellHeightPx());
        terminal.input().setMouseGeometry(cols * cw, rows * ch, cw, ch);
        return terminal.input().encodeMouse(new TerminalInput.MouseEvent(action, button, modifiers(event.modifiers()),
                x * cw, y * ch));
    }

    private static int modifiers(KeyModifiers m) {
        return (m.shift() ? TerminalInput.SHIFT : 0) | (m.ctrl() ? TerminalInput.CTRL : 0)
                | (m.alt() || m.meta() ? TerminalInput.ALT : 0) | (m.superKey() ? TerminalInput.SUPER : 0);
    }
}
