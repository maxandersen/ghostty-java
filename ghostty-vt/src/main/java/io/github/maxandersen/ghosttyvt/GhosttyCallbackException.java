package io.github.maxandersen.ghosttyvt;

/**
 * A Java callback (e.g. a {@link PtyWriter}) threw while invoked from native code.
 *
 * <p>Exceptions never propagate into C: they are caught at the upcall boundary and the native
 * callback returns normally (with a "failed"/"no value" result where the callback has one).
 * The first failure is rethrown wrapped in this exception when the terminal operation that
 * triggered it (write, resize, ...) returns; later failures from the same call are attached as
 * suppressed exceptions.
 */
public final class GhosttyCallbackException extends RuntimeException {
    GhosttyCallbackException(String callback, Throwable cause) {
        super("Terminal callback '" + callback + "' threw " + cause, cause);
    }
}
