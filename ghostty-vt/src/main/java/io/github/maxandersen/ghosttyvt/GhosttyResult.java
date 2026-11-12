package io.github.maxandersen.ghosttyvt;

/** {@code GhosttyResult} codes from {@code include/ghostty/vt/types.h}. */
public enum GhosttyResult {
    SUCCESS(0),
    OUT_OF_MEMORY(-1),
    INVALID_VALUE(-2),
    OUT_OF_SPACE(-3),
    NO_VALUE(-4),
    IO_ERROR(-5),
    LIMIT_EXCEEDED(-6),
    REJECTED(-7),
    UNSUPPORTED(-8),
    /** A code this facade does not know (newer library). See {@link GhosttyException#code()}. */
    UNKNOWN(Integer.MIN_VALUE);

    private final int code;

    GhosttyResult(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static GhosttyResult of(int code) {
        for (GhosttyResult r : values()) {
            if (r.code == code) return r;
        }
        return UNKNOWN;
    }
}
