package io.github.maxandersen.ghosttyvt;

/**
 * Cursor as captured by the last {@link RenderState#update()} ({@code GhosttyRenderStateCursor}).
 *
 * @param inViewport    whether the cursor is inside the captured viewport
 * @param x             viewport column, or -1 if not in the viewport
 * @param y             viewport row, or -1 if not in the viewport
 * @param wideTail      cursor sits on the tail of a wide character
 * @param visible       visible per terminal modes (DECTCEM)
 * @param blinking      should blink per terminal modes
 * @param passwordInput cursor is at a password prompt
 * @param style         visual shape
 */
public record Cursor(boolean inViewport, int x, int y, boolean wideTail, boolean visible, boolean blinking,
                     boolean passwordInput, CursorStyle style) {}
