package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyMouseEncoderSize;
import dk.xam.ghostty.vt.ffm.generated.GhosttyMousePosition;
import dk.xam.ghostty.vt.ffm.generated.GhosttyString;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * Input encoding: turns host key/mouse/focus/paste events into the bytes the running program
 * expects, honoring the terminal's current modes (cursor-key mode, Kitty keyboard flags, mouse
 * tracking/format, bracketed paste, focus reporting). Encoders are synced from the terminal
 * ({@code ghostty_*_encoder_set_from_terminal}) before every encode.
 *
 * <p>The returned bytes are for <em>your</em> PTY/transport; this library never writes to a
 * process. An empty array means "nothing to send".
 */
public final class TerminalInput {
    private final GhosttyTerminal t;
    private final MemorySegment keyEncoder, keyEvent, mouseEncoder, mouseEvent;
    private boolean closed;

    /** Modifier bits ({@code GHOSTTY_MODS_*}). */
    public static final int SHIFT = GHOSTTY_MODS_SHIFT(), CTRL = GHOSTTY_MODS_CTRL(), ALT = GHOSTTY_MODS_ALT(),
            SUPER = GHOSTTY_MODS_SUPER(), CAPS_LOCK = GHOSTTY_MODS_CAPS_LOCK(), NUM_LOCK = GHOSTTY_MODS_NUM_LOCK();

    /** Physical keys for hosts that don't use the generated bindings. */
    public enum Key {
        ENTER(GHOSTTY_KEY_ENTER()),
        BACKSPACE(GHOSTTY_KEY_BACKSPACE()),
        TAB(GHOSTTY_KEY_TAB()),
        ESCAPE(GHOSTTY_KEY_ESCAPE()),
        HOME(GHOSTTY_KEY_HOME()),
        END(GHOSTTY_KEY_END()),
        DELETE(GHOSTTY_KEY_DELETE()),
        INSERT(GHOSTTY_KEY_INSERT()),
        PAGE_UP(GHOSTTY_KEY_PAGE_UP()),
        PAGE_DOWN(GHOSTTY_KEY_PAGE_DOWN()),
        ARROW_UP(GHOSTTY_KEY_ARROW_UP()),
        ARROW_DOWN(GHOSTTY_KEY_ARROW_DOWN()),
        ARROW_LEFT(GHOSTTY_KEY_ARROW_LEFT()),
        ARROW_RIGHT(GHOSTTY_KEY_ARROW_RIGHT()),
        F1(GHOSTTY_KEY_F1()),
        F2(GHOSTTY_KEY_F2()),
        F3(GHOSTTY_KEY_F3()),
        F4(GHOSTTY_KEY_F4()),
        F5(GHOSTTY_KEY_F5()),
        F6(GHOSTTY_KEY_F6()),
        F7(GHOSTTY_KEY_F7()),
        F8(GHOSTTY_KEY_F8()),
        F9(GHOSTTY_KEY_F9()),
        F10(GHOSTTY_KEY_F10()),
        F11(GHOSTTY_KEY_F11()),
        F12(GHOSTTY_KEY_F12()),
        F13(GHOSTTY_KEY_F13()),
        F14(GHOSTTY_KEY_F14()),
        F15(GHOSTTY_KEY_F15()),
        F16(GHOSTTY_KEY_F16()),
        F17(GHOSTTY_KEY_F17()),
        F18(GHOSTTY_KEY_F18()),
        F19(GHOSTTY_KEY_F19()),
        F20(GHOSTTY_KEY_F20()),
        F21(GHOSTTY_KEY_F21()),
        F22(GHOSTTY_KEY_F22()),
        F23(GHOSTTY_KEY_F23()),
        F24(GHOSTTY_KEY_F24()),
        SHIFT_LEFT(GHOSTTY_KEY_SHIFT_LEFT()),
        CONTROL_LEFT(GHOSTTY_KEY_CONTROL_LEFT()),
        ALT_LEFT(GHOSTTY_KEY_ALT_LEFT());

        private final int code;
        Key(int code) { this.code = code; }

        public KeyEvent press(int mods) {
            return KeyEvent.press(code, mods, null, 0);
        }
    }

    public static KeyEvent letter(char lowerCase, int mods) {
        if (lowerCase < 'a' || lowerCase > 'z') throw new IllegalArgumentException("Expected a-z");
        return KeyEvent.press(GHOSTTY_KEY_A() + lowerCase - 'a', mods, null, lowerCase);
    }

    /** Printable key by unshifted code point. Use zero when the host only provides typed text. */
    public static KeyEvent printable(int base, int mods) {
        if (base >= 'a' && base <= 'z') return letter((char) base, mods);
        int key = switch (base) {
            case ' ' -> GHOSTTY_KEY_SPACE();
            case '`' -> GHOSTTY_KEY_BACKQUOTE();
            case '-' -> GHOSTTY_KEY_MINUS();
            case '=' -> GHOSTTY_KEY_EQUAL();
            case '[' -> GHOSTTY_KEY_BRACKET_LEFT();
            case ']' -> GHOSTTY_KEY_BRACKET_RIGHT();
            case '\\' -> GHOSTTY_KEY_BACKSLASH();
            case ';' -> GHOSTTY_KEY_SEMICOLON();
            case '\'' -> GHOSTTY_KEY_QUOTE();
            case ',' -> GHOSTTY_KEY_COMMA();
            case '.' -> GHOSTTY_KEY_PERIOD();
            case '/' -> GHOSTTY_KEY_SLASH();
            default -> base >= '0' && base <= '9' ? GHOSTTY_KEY_DIGIT_0() + base - '0' : GHOSTTY_KEY_UNIDENTIFIED();
        };
        return KeyEvent.press(key, mods, null, base);
    }

    public enum KeyAction { RELEASE, PRESS, REPEAT }

    public enum MouseAction { PRESS, RELEASE, MOTION }

    /**
     * A key event.
     *
     * @param key                a {@code GHOSTTY_KEY_*} value from the generated bindings
     *                           (e.g. {@code GhosttyVt.GHOSTTY_KEY_C()}); physical key, layout independent
     * @param action             press/release/repeat
     * @param mods               {@link #CTRL} | {@link #SHIFT} ...
     * @param text               text the key produced, or null
     * @param unshiftedCodePoint code point of the key without modifiers (e.g. 'c'), or 0
     */
    public record KeyEvent(int key, KeyAction action, int mods, String text, int unshiftedCodePoint) {
        public static KeyEvent press(int key, int mods, String text, int unshiftedCodePoint) {
            return new KeyEvent(key, KeyAction.PRESS, mods, text, unshiftedCodePoint);
        }
    }

    /**
     * A mouse event in surface pixels.
     *
     * @param button 0 for none (motion), 1 left, 2 right, 3 middle, 4/5 wheel, ... ({@code GhosttyMouseButton})
     */
    public record MouseEvent(MouseAction action, int button, int mods, float x, float y) {}

    TerminalInput(GhosttyTerminal t) {
        this.t = t;
        MemorySegment ke = MemorySegment.NULL, kv = MemorySegment.NULL, me = MemorySegment.NULL, mv = MemorySegment.NULL;
        try (Arena a = Arena.ofConfined()) {
            MemorySegment out = a.allocate(C_POINTER);
            GhosttyException.check(ghostty_key_encoder_new(MemorySegment.NULL, out), "ghostty_key_encoder_new");
            ke = out.get(C_POINTER, 0);
            GhosttyException.check(ghostty_key_event_new(MemorySegment.NULL, out), "ghostty_key_event_new");
            kv = out.get(C_POINTER, 0);
            GhosttyException.check(ghostty_mouse_encoder_new(MemorySegment.NULL, out), "ghostty_mouse_encoder_new");
            me = out.get(C_POINTER, 0);
            GhosttyException.check(ghostty_mouse_event_new(MemorySegment.NULL, out), "ghostty_mouse_event_new");
            mv = out.get(C_POINTER, 0);
        } catch (RuntimeException e) {
            ghostty_mouse_event_free(mv);
            ghostty_mouse_encoder_free(me);
            ghostty_key_event_free(kv);
            ghostty_key_encoder_free(ke);
            throw e;
        }
        keyEncoder = ke;
        keyEvent = kv;
        mouseEncoder = me;
        mouseEvent = mv;
    }

    /** Encodes a key event for the current terminal modes. */
    public byte[] encodeKey(KeyEvent e) {
        return encodeKey(e, 0);
    }

    /** Encode a key with the modifiers consumed by its layout, e.g. Shift for uppercase text. */
    public byte[] encodeKey(KeyEvent e, int consumedMods) {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            checkOpen();
            GhosttyException.check(ghostty_key_encoder_set_from_terminal(keyEncoder, t.handle()), "ghostty_key_encoder_set_from_terminal");
            // Syncing terminal modes also resets the macOS Option policy. ALT here means
            // terminal Alt unless the host says the layout consumed it to produce text.
            if ((e.mods() & ALT) != 0 && (consumedMods & ALT) == 0) {
                GhosttyException.check(ghostty_key_encoder_set(keyEncoder, GHOSTTY_KEY_ENCODER_OPT_MACOS_OPTION_AS_ALT(),
                        a.allocateFrom(JAVA_INT, GHOSTTY_OPTION_AS_ALT_TRUE())), "ghostty_key_encoder_set(MACOS_OPTION_AS_ALT)");
            }
            GhosttyException.check(ghostty_key_event_set_key(keyEvent, e.key()), "ghostty_key_event_set_key");
            GhosttyException.check(ghostty_key_event_set_action(keyEvent, e.action().ordinal()), "ghostty_key_event_set_action");
            GhosttyException.check(ghostty_key_event_set_mods(keyEvent, (short) e.mods()), "ghostty_key_event_set_mods");
            GhosttyException.check(ghostty_key_event_set_consumed_mods(keyEvent, (short) consumedMods), "ghostty_key_event_set_consumed_mods");
            GhosttyException.check(ghostty_key_event_set_unshifted_codepoint(keyEvent, e.unshiftedCodePoint()), "ghostty_key_event_set_unshifted_codepoint");
            // The event borrows the text (does not copy): it lives in `a` until after encode.
            MemorySegment s = GhosttyString.allocate(a);
            if (e.text() != null && !e.text().isEmpty()) {
                byte[] b = e.text().getBytes(StandardCharsets.UTF_8);
                GhosttyString.ptr(s, a.allocateFrom(JAVA_BYTE, b));
                GhosttyString.len(s, b.length);
            } else {
                GhosttyString.ptr(s, MemorySegment.NULL);
                GhosttyString.len(s, 0);
            }
            GhosttyException.check(ghostty_key_event_set_utf8(keyEvent, s), "ghostty_key_event_set_utf8");
            try {
                return encode(a, (buf, len, written) -> ghostty_key_encoder_encode(keyEncoder, keyEvent, buf, len, written),
                        "ghostty_key_encoder_encode");
            } finally {
                GhosttyString.ptr(s, MemorySegment.NULL);
                GhosttyString.len(s, 0);
                ghostty_key_event_set_utf8(keyEvent, s); // drop the borrowed pointer before `a` closes
            }
        } finally {
            t.exit();
        }
    }

    /**
     * Sets the surface geometry used to convert pixel positions to cells. Call on resize.
     * Terminal size replies use this cell size so they match the coordinates in pixel mouse reports.
     */
    public void setMouseGeometry(int screenWidthPx, int screenHeightPx, int cellWidthPx, int cellHeightPx) {
        if (screenWidthPx <= 0 || screenHeightPx <= 0 || cellWidthPx <= 0 || cellHeightPx <= 0)
            throw new IllegalArgumentException("mouse geometry must be positive");
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            checkOpen();
            MemorySegment sz = GhosttyMouseEncoderSize.allocate(a);
            GhosttyMouseEncoderSize.size(sz, GhosttyMouseEncoderSize.sizeof());
            GhosttyMouseEncoderSize.screen_width(sz, screenWidthPx);
            GhosttyMouseEncoderSize.screen_height(sz, screenHeightPx);
            GhosttyMouseEncoderSize.cell_width(sz, cellWidthPx);
            GhosttyMouseEncoderSize.cell_height(sz, cellHeightPx);
            GhosttyException.check(ghostty_mouse_encoder_set(mouseEncoder, GHOSTTY_MOUSE_ENCODER_OPT_SIZE(), sz),
                    "ghostty_mouse_encoder_set(SIZE)");
            t.mouseCellSize(cellWidthPx, cellHeightPx);
        } finally {
            t.exit();
        }
    }

    /**
     * Encodes a mouse event. Returns an empty array when the program has not enabled mouse
     * tracking (or the event is filtered by the tracking mode).
     */
    public byte[] encodeMouse(MouseEvent e) {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            checkOpen();
            GhosttyException.check(ghostty_mouse_encoder_set_from_terminal(mouseEncoder, t.handle()), "ghostty_mouse_encoder_set_from_terminal");
            GhosttyException.check(ghostty_mouse_event_set_action(mouseEvent, e.action().ordinal()), "ghostty_mouse_event_set_action");
            if (e.button() == 0) GhosttyException.check(ghostty_mouse_event_clear_button(mouseEvent), "ghostty_mouse_event_clear_button");
            else GhosttyException.check(ghostty_mouse_event_set_button(mouseEvent, e.button()), "ghostty_mouse_event_set_button");
            GhosttyException.check(ghostty_mouse_event_set_mods(mouseEvent, (short) e.mods()), "ghostty_mouse_event_set_mods");
            MemorySegment pos = GhosttyMousePosition.allocate(a);
            GhosttyMousePosition.x(pos, e.x());
            GhosttyMousePosition.y(pos, e.y());
            GhosttyException.check(ghostty_mouse_event_set_position(mouseEvent, pos), "ghostty_mouse_event_set_position");
            return encode(a, (buf, len, written) -> ghostty_mouse_encoder_encode(mouseEncoder, mouseEvent, buf, len, written),
                    "ghostty_mouse_encoder_encode");
        } finally {
            t.exit();
        }
    }

    /**
     * Encodes a focus change ({@code CSI I}/{@code CSI O}) if the program enabled focus reporting
     * (mode 1004); otherwise returns an empty array.
     */
    public byte[] encodeFocus(boolean gained) {
        if (!t.mode(TerminalMode.FOCUS_EVENT)) return new byte[0];
        try (Arena a = Arena.ofConfined()) {
            int ev = gained ? GHOSTTY_FOCUS_GAINED() : GHOSTTY_FOCUS_LOST();
            return encode(a, (buf, len, written) -> ghostty_focus_encode(ev, buf, len, written), "ghostty_focus_encode");
        }
    }

    /**
     * Ask the host before encoding unsafe text. No terminal lock is held during
     * confirmation. A declined paste produces no bytes, not even bracket markers.
     */
    public byte[] encodePaste(String text, java.util.function.Predicate<String> confirmUnsafe) {
        if (text.isEmpty() || (!isPasteSafe(text) && !confirmUnsafe.test(text))) return new byte[0];
        return encodePaste(text);
    }

    /**
     * Encodes pasted text, using bracketed paste if the program enabled mode 2004 and stripping
     * unsafe control bytes the way libghostty-vt does. Check {@link #isPasteSafe(String)} first
     * and ask the user to confirm unsafe pastes.
     */
    public byte[] encodePaste(String text) {
        boolean bracketed = t.mode(TerminalMode.BRACKETED_PASTE);
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        try (Arena a = Arena.ofConfined()) {
            MemorySegment data = a.allocate(Math.max(1, b.length));
            MemorySegment.copy(b, 0, data, JAVA_BYTE, 0, b.length); // modified in place by the encoder
            return encode(a, (buf, len, written) -> ghostty_paste_encode(data, b.length, bracketed, buf, len, written),
                    "ghostty_paste_encode");
        }
    }

    /** {@code ghostty_paste_is_safe}: false if the text could inject commands (e.g. contains newlines). */
    public static boolean isPasteSafe(String text) {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        try (Arena a = Arena.ofConfined()) {
            return ghostty_paste_is_safe(a.allocateFrom(JAVA_BYTE, b), b.length);
        }
    }

    @FunctionalInterface
    private interface Encoder {
        int encode(MemorySegment buf, long len, MemorySegment written);
    }

    /** Two-pass encode honoring the OUT_OF_SPACE + required-size convention. */
    private static byte[] encode(Arena a, Encoder enc, String op) {
        MemorySegment written = a.allocate(JAVA_LONG);
        MemorySegment buf = a.allocate(128);
        int r = enc.encode(buf, buf.byteSize(), written);
        if (r == GHOSTTY_OUT_OF_SPACE()) {
            buf = a.allocate(written.get(JAVA_LONG, 0));
            r = enc.encode(buf, buf.byteSize(), written);
        }
        GhosttyException.check(r, op);
        return buf.asSlice(0, written.get(JAVA_LONG, 0)).toArray(JAVA_BYTE);
    }

    private void checkOpen() {
        if (closed) throw new IllegalStateException("terminal is closed");
    }

    /** Called by the terminal on close, under its lock. */
    void closeNative() {
        if (closed) return;
        closed = true;
        ghostty_mouse_event_free(mouseEvent);
        ghostty_mouse_encoder_free(mouseEncoder);
        ghostty_key_event_free(keyEvent);
        ghostty_key_encoder_free(keyEncoder);
    }
}
