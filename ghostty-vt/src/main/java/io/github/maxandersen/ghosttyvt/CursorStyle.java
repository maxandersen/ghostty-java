package io.github.maxandersen.ghosttyvt;

/** {@code GhosttyCursorStyle}. */
public enum CursorStyle {
    BAR, BLOCK, UNDERLINE, BLOCK_HOLLOW;

    static CursorStyle of(int v) {
        CursorStyle[] all = values();
        return v >= 0 && v < all.length ? all[v] : BLOCK;
    }
}
