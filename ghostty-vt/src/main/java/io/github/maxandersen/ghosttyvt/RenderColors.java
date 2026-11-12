package io.github.maxandersen.ghosttyvt;

import java.util.OptionalInt;

/**
 * Colors captured by the last {@link RenderState#update()}. RGB values are packed {@code 0xRRGGBB}.
 *
 * @param background default/current background
 * @param foreground default/current foreground
 * @param cursor     explicit cursor color, if the terminal has one
 * @param palette    active 256-color palette (defensive copy on access)
 */
public record RenderColors(int background, int foreground, OptionalInt cursor, int[] palette) {
    public RenderColors {
        palette = palette.clone();
    }

    @Override
    public int[] palette() {
        return palette.clone();
    }

    /** Resolve a palette index. */
    public int paletteColor(int index) {
        return palette[index];
    }
}
