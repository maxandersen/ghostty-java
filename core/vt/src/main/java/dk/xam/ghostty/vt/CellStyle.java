package dk.xam.ghostty.vt;

/**
 * Owned, immutable copy of a cell's {@code GhosttyStyle}.
 *
 * @param foreground     style foreground (unresolved; see {@link TerminalCell#foregroundRgb()} for resolved)
 * @param background     style background
 * @param underlineColor underline color
 * @param flags          raw {@code GhosttyStyleFlags} bits
 */
public record CellStyle(TerminalColor foreground, TerminalColor background, TerminalColor underlineColor, int flags) {

    public static final int BOLD = 1;
    public static final int ITALIC = 1 << 1;
    public static final int FAINT = 1 << 2;
    public static final int BLINK = 1 << 3;
    public static final int INVERSE = 1 << 4;
    public static final int INVISIBLE = 1 << 5;
    public static final int STRIKETHROUGH = 1 << 6;
    public static final int OVERLINE = 1 << 7;
    static final int UNDERLINE_SHIFT = 8;
    static final int UNDERLINE_MASK = 0x7 << UNDERLINE_SHIFT;

    public static final CellStyle DEFAULT =
            new CellStyle(TerminalColor.DEFAULT, TerminalColor.DEFAULT, TerminalColor.DEFAULT, 0);

    public boolean bold() { return (flags & BOLD) != 0; }
    public boolean italic() { return (flags & ITALIC) != 0; }
    public boolean faint() { return (flags & FAINT) != 0; }
    public boolean blink() { return (flags & BLINK) != 0; }
    public boolean inverse() { return (flags & INVERSE) != 0; }
    public boolean invisible() { return (flags & INVISIBLE) != 0; }
    public boolean strikethrough() { return (flags & STRIKETHROUGH) != 0; }
    public boolean overline() { return (flags & OVERLINE) != 0; }

    public Underline underline() {
        return underline(flags);
    }

    /** Decode underline without allocating an owned style for a borrowed cell. */
    public static Underline underline(int flags) {
        return Underline.of((flags & UNDERLINE_MASK) >> UNDERLINE_SHIFT);
    }

    public boolean isDefault() {
        return equals(DEFAULT);
    }
}
