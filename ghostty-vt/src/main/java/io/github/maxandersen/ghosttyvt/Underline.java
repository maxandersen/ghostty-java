package io.github.maxandersen.ghosttyvt;

/** Underline style ({@code GhosttySgrUnderline}). */
public enum Underline {
    NONE, SINGLE, DOUBLE, CURLY, DOTTED, DASHED;

    private static final Underline[] VALUES = values();

    static Underline of(int v) {
        Underline[] all = VALUES;
        return v >= 0 && v < all.length ? all[v] : SINGLE;
    }
}
