package io.github.maxandersen.ghosttyvt;

/**
 * A borrowed view ({@link TerminalRow}, {@link CellView}) was used after the
 * {@link RenderState} that produced it was updated or closed.
 */
public final class StaleViewException extends IllegalStateException {
    StaleViewException(String message) {
        super(message);
    }
}
