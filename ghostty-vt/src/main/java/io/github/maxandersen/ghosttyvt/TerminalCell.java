package io.github.maxandersen.ghosttyvt;

import java.util.Arrays;

/**
 * Owned, immutable snapshot of one cell. Safe to keep after the render state changes.
 * For per-frame rendering prefer the allocation-free {@link CellView} via
 * {@link TerminalRow#forEachCell(CellVisitor)}.
 *
 * @param column        column index
 * @param text          full grapheme cluster as a String ("" for an empty cell)
 * @param codePoints    grapheme code points (base first); empty for an empty cell
 * @param width         wide-character role of the cell
 * @param style         the cell's style
 * @param foregroundRgb resolved foreground {@code 0xRRGGBB}, or -1 if the cell uses the default
 * @param backgroundRgb resolved background {@code 0xRRGGBB}, or -1 if the cell uses the default
 * @param hasHyperlink  whether an OSC 8 hyperlink is attached (see {@link GhosttyTerminal#hyperlinkAt})
 * @param selected      inside the terminal's current selection
 */
public record TerminalCell(int column, String text, int[] codePoints, CellWidth width, CellStyle style,
                           int foregroundRgb, int backgroundRgb, boolean hasHyperlink, boolean selected) {
    public TerminalCell {
        codePoints = codePoints.clone();
    }

    /** Base code point, or 0 for an empty cell. */
    public int codePoint() {
        return codePoints.length == 0 ? 0 : codePoints[0];
    }

    @Override
    public int[] codePoints() {
        return codePoints.clone();
    }

    public boolean isEmpty() {
        return codePoints.length == 0;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TerminalCell c && column == c.column && text.equals(c.text)
                && Arrays.equals(codePoints, c.codePoints) && width == c.width && style.equals(c.style)
                && foregroundRgb == c.foregroundRgb && backgroundRgb == c.backgroundRgb
                && hasHyperlink == c.hasHyperlink && selected == c.selected;
    }

    @Override
    public int hashCode() {
        return 31 * column + text.hashCode();
    }
}
