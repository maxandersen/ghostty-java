package io.github.maxandersen.ghosttyvt;

/**
 * A terminal mode: a DEC private mode ({@code CSI ? n h}) or an ANSI mode ({@code CSI n h}).
 * Packed natively as {@code GhosttyMode} (see {@code modes.h}).
 */
public record TerminalMode(int value, boolean ansi) {
    public TerminalMode {
        if (value < 0 || value > 0x7FFF) throw new IllegalArgumentException("mode value out of range: " + value);
    }

    public static TerminalMode dec(int value) { return new TerminalMode(value, false); }
    public static TerminalMode ansi(int value) { return new TerminalMode(value, true); }

    public static final TerminalMode INSERT = ansi(4);
    public static final TerminalMode LINEFEED = ansi(20);
    public static final TerminalMode CURSOR_KEYS = dec(1);
    public static final TerminalMode ORIGIN = dec(6);
    public static final TerminalMode WRAPAROUND = dec(7);
    public static final TerminalMode CURSOR_BLINKING = dec(12);
    public static final TerminalMode CURSOR_VISIBLE = dec(25);
    public static final TerminalMode KEYPAD_KEYS = dec(66);
    public static final TerminalMode MOUSE_EVENT_X10 = dec(9);
    public static final TerminalMode MOUSE_EVENT_NORMAL = dec(1000);
    public static final TerminalMode MOUSE_EVENT_BUTTON = dec(1002);
    public static final TerminalMode MOUSE_EVENT_ANY = dec(1003);
    public static final TerminalMode FOCUS_EVENT = dec(1004);
    public static final TerminalMode MOUSE_FORMAT_SGR = dec(1006);
    public static final TerminalMode ALT_SCREEN = dec(1047);
    public static final TerminalMode ALT_SCREEN_SAVE_CURSOR_CLEAR_ENTER = dec(1049);
    public static final TerminalMode BRACKETED_PASTE = dec(2004);
    public static final TerminalMode SYNCHRONIZED_OUTPUT = dec(2026);
    public static final TerminalMode GRAPHEME_CLUSTER = dec(2027);
    public static final TerminalMode IN_BAND_SIZE_REPORTS = dec(2048);

    short packed() {
        return io.github.maxandersen.ghosttyvt.ffm.GhosttyInline.modeNew(value, ansi);
    }
}
