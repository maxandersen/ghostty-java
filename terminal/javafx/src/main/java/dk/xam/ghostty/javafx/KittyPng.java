package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.KittyGraphics;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Optional ImageIO decoder for Kitty f=100 uploads. Does not require the JavaFX thread. */
public final class KittyPng {
    private static final KittyGraphics.PngDecoder DECODER = KittyPng::decode;

    private KittyPng() {}

    /** Call at startup before other threads use libghostty, not when opening each view. */
    public static void install() {
        KittyGraphics.installPngDecoder(DECODER);
    }

    static KittyGraphics.DecodedPng decode(byte[] png) throws IOException {
        var readers = ImageIO.getImageReadersByFormatName("PNG");
        if (!readers.hasNext()) return null;
        var reader = readers.next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
            reader.setInput(input, true, true);
            int w = reader.getWidth(0), h = reader.getHeight(0);
            // Bound the raster before ImageIO allocates it, independently of terminal storage.
            if (w <= 0 || h <= 0 || w > 16384 || h > 16384 || (long) w * h > 16 * 1024 * 1024)
                return null;
            var image = reader.read(0);
            var pixels = ByteBuffer.allocate(w * h * 4);
            var row = new int[w];
            for (int y = 0; y < h; y++) {
                image.getRGB(0, y, w, 1, row, 0, w);
                for (int argb : row) pixels.putInt(Integer.rotateLeft(argb, 8));
            }
            return new KittyGraphics.DecodedPng(w, h, pixels.array());
        } finally {
            reader.dispose();
        }
    }
}
