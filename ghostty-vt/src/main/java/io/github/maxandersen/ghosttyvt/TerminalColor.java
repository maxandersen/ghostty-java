package io.github.maxandersen.ghosttyvt;

/** A color as specified by a style: the default, a 256-color palette index, or 24-bit RGB. */
public sealed interface TerminalColor {

    /** No color set; draw with the terminal default. */
    record Default() implements TerminalColor {}

    /** Palette index 0..255 (0..15 are the ANSI colors). */
    record Palette(int index) implements TerminalColor {
        public Palette {
            if (index < 0 || index > 255) throw new IllegalArgumentException("palette index " + index);
        }
    }

    /** 24-bit RGB. */
    record Rgb(int r, int g, int b) implements TerminalColor {
        public Rgb {
            if ((r | g | b) >>> 8 != 0) throw new IllegalArgumentException("rgb out of range");
        }

        /** Packed {@code 0xRRGGBB}. */
        public int packed() {
            return (r << 16) | (g << 8) | b;
        }

        public static Rgb ofPacked(int rgb) {
            return new Rgb((rgb >> 16) & 0xff, (rgb >> 8) & 0xff, rgb & 0xff);
        }
    }

    TerminalColor DEFAULT = new Default();
}
