package io.github.maxandersen.ghosttyvt;

/** Underline style ({@code GhosttySgrUnderline}). */
public enum Underline {
    NONE, SINGLE, DOUBLE, CURLY, DOTTED, DASHED;

    static Underline of(int v) {
        Underline[] all = values();
        return v >= 0 && v < all.length ? all[v] : SINGLE;
    }
}
