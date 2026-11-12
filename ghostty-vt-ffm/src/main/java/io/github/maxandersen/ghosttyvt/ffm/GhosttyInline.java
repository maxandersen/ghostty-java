package io.github.maxandersen.ghosttyvt.ffm;

/**
 * Java equivalents of the {@code static inline} helpers and function-like macros in the public
 * headers. These have no exported symbol, so jextract cannot bind them (and it therefore also
 * skips macros built on them, such as {@code GHOSTTY_MODE_BRACKETED_PASTE}).
 *
 * <p>Each method cites the header it mirrors; {@code GhosttyInlineTest} checks them against the
 * native library where a native equivalent exists.
 */
public final class GhosttyInline {
    private GhosttyInline() {}

    /** {@code ghostty_mode_new} (modes.h): value in bits 0-14, ANSI flag in bit 15. */
    public static short modeNew(int value, boolean ansi) {
        if (value < 0 || value > 0x7FFF) throw new IllegalArgumentException("mode value out of range: " + value);
        return (short) ((value & 0x7FFF) | (ansi ? 0x8000 : 0));
    }

    /** {@code ghostty_mode_value} (modes.h). */
    public static int modeValue(short mode) {
        return mode & 0x7FFF;
    }

    /** {@code ghostty_mode_ansi} (modes.h). */
    public static boolean modeAnsi(short mode) {
        return (mode & 0x8000) != 0;
    }

    /** {@code GHOSTTY_STYLE_UNDERLINE(style)} (style.h), applied to {@code GhosttyStyle.flags}. */
    public static int styleUnderline(short flags) {
        return (flags & 0x0700) >> 8;
    }
}
