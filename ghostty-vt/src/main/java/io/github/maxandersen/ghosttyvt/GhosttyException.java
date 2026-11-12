package io.github.maxandersen.ghosttyvt;

/** A libghostty-vt call returned an error {@code GhosttyResult}. */
public class GhosttyException extends RuntimeException {
    private final int code;
    private final String operation;

    public GhosttyException(String operation, int code) {
        super(operation + " failed: " + GhosttyResult.of(code) + " (" + code + ")");
        this.code = code;
        this.operation = operation;
    }

    /** The raw native result code. */
    public int code() {
        return code;
    }

    public GhosttyResult result() {
        return GhosttyResult.of(code);
    }

    /** Native function (and key, if any) that failed. */
    public String operation() {
        return operation;
    }

    static void check(int code, String operation) {
        if (code != 0) throw new GhosttyException(operation, code);
    }
}
