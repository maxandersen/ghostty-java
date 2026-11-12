package io.github.maxandersen.ghosttyvt;

/**
 * Viewport position within the scrollback ({@code GhosttyTerminalScrollbar}), in rows.
 *
 * @param total  total rows (scrollback + active area)
 * @param offset first visible row
 * @param length visible rows
 */
public record Scrollbar(long total, long offset, long length) {
    /** Whether the viewport shows the bottom (active area). */
    public boolean atBottom() {
        return offset + length >= total;
    }
}
