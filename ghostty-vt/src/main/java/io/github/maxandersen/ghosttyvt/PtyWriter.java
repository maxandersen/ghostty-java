package io.github.maxandersen.ghosttyvt;

/**
 * Receives bytes the terminal wants to send back to the program (query replies such as DA, DSR,
 * DECRQM). Forward them to your PTY/transport. Invoked synchronously on the thread that called
 * {@link GhosttyTerminal#write}; the array is a fresh copy owned by the receiver.
 *
 * <p>Must not call {@code write}/{@code resize}/{@code reset}/{@code close} on the same terminal
 * (libghostty-vt is not reentrant); queue the bytes instead if your transport loops back.
 */
@FunctionalInterface
public interface PtyWriter {
    void write(byte[] bytes);
}
