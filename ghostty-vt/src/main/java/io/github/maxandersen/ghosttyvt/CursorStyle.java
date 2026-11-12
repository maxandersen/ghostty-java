package io.github.maxandersen.ghosttyvt;

/** {@code GhosttyCursorStyle}. */
public enum CursorStyle {
    BAR, BLOCK, UNDERLINE, BLOCK_HOLLOW;

    private static final CursorStyle[] VALUES = values();

    static CursorStyle of(int v) {
        CursorStyle[] all = VALUES;
        return v >= 0 && v < all.length ? all[v] : BLOCK;
    }
}
