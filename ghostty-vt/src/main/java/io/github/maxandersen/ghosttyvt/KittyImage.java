package io.github.maxandersen.ghosttyvt;

/**
 * Owned metadata of a stored Kitty image ({@code GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_*}).
 * Pixels are always decoded (PNG/zlib handled at transmission time) in {@link #format()}.
 *
 * @param generation changes whenever the pixels change, including animation frame changes
 */
public record KittyImage(int id, int number, int width, int height, PixelFormat format, long generation,
                         long pixelBytes) {

    /** {@code GhosttyKittyImageFormat}. PNG never appears for stored pixels (decoded to RGBA). */
    public enum PixelFormat {
        RGB(3), RGBA(4), PNG(0), GRAY_ALPHA(2), GRAY(1);

        public final int bytesPerPixel;

        PixelFormat(int bpp) {
            this.bytesPerPixel = bpp;
        }
    }
}
