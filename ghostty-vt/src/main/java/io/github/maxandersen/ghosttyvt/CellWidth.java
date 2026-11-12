package io.github.maxandersen.ghosttyvt;

/** {@code GhosttyCellWide}. */
public enum CellWidth {
    /** Single-column cell. */
    NARROW,
    /** First column of a double-width character. */
    WIDE,
    /** Second column of a double-width character; holds no text. */
    SPACER_TAIL,
    /** End-of-row placeholder when a wide character wrapped to the next row; holds no text. */
    SPACER_HEAD;

    private static final CellWidth[] VALUES = values();

    static CellWidth of(int v) {
        CellWidth[] all = VALUES;
        return v >= 0 && v < all.length ? all[v] : NARROW;
    }
}
