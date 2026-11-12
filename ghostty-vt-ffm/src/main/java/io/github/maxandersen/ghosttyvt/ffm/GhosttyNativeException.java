package io.github.maxandersen.ghosttyvt.ffm;

/** Thrown when libghostty-vt cannot be located, loaded or verified. */
public final class GhosttyNativeException extends RuntimeException {
    public GhosttyNativeException(String message) {
        super(message);
    }

    public GhosttyNativeException(String message, Throwable cause) {
        super(message, cause);
    }
}
