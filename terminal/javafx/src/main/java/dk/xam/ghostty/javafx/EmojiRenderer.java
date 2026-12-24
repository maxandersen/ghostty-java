package dk.xam.ghostty.javafx;

import javafx.scene.canvas.GraphicsContext;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;

import java.awt.Color;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.LinkedHashMap;

/** JavaFX can split a single emoji cluster into multiple independently scaled glyphs. */
public final class EmojiRenderer {
    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);
    private static final Font FONT = emojiFont();
    private final LinkedHashMap<String, WritableImage> images = new LinkedHashMap<>();

    private final boolean supported;

    private EmojiRenderer() {
        var sample = FONT == null ? null : shape("👩‍💻");
        supported = sample != null;
        if (supported) images.put("👩‍💻", sample);
    }

    /** Whether the warm-up sequence produced a single color glyph. Other sequences may fall back. */
    public boolean isSupported() {
        return supported;
    }

    /**
     * Initialize Java2D and rasterize a sample up front. May run on a worker before
     * JavaFX startup. Once published, share across views on the FX thread only.
     */
    public static EmojiRenderer create() {
        return new EmojiRenderer();
    }

    private static Font emojiFont() {
        for (String family : new String[]{"Apple Color Emoji", "Segoe UI Emoji", "Noto Color Emoji"}) {
            var font = new Font(family, Font.PLAIN, 32);
            if (font.getFamily().equalsIgnoreCase(family)) return font;
        }
        return null;
    }

    boolean draw(GraphicsContext g, String text, double x, double y, double w, double h) {
        if (!supported) return false;
        var image = images.get(text);
        if (image == null) {
            if (images.containsKey(text)) return false;
            image = shape(text);
            if (images.size() >= 128) images.pollFirstEntry();
            images.put(text, image);
            if (image == null) return false;
        }
        double scale = Math.min(w / image.getWidth(), h / image.getHeight());
        double width = image.getWidth() * scale, height = image.getHeight() * scale;
        g.drawImage(image, x + (w - width) / 2, y + (h - height) / 2, width, height);
        return true;
    }

    private static WritableImage shape(String text) {
        var glyph = FONT.layoutGlyphVector(CONTEXT, text.toCharArray(), 0, text.length(), Font.LAYOUT_LEFT_TO_RIGHT);
        if (glyph.getNumGlyphs() != 1 || glyph.getGlyphCode(0) == FONT.getMissingGlyphCode()) return null;
        var bounds = glyph.getPixelBounds(CONTEXT, 0, 0);
        if (bounds.isEmpty()) return null;
        var buffer = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_INT_ARGB_PRE);
        var graphics = buffer.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.drawGlyphVector(glyph, -bounds.x, -bounds.y);
        } finally {
            graphics.dispose();
        }
        int[] pixels = ((DataBufferInt) buffer.getRaster().getDataBuffer()).getData();
        // Leave monochrome glyphs to JavaFX so they inherit the cell foreground.
        boolean color = false;
        for (int pixel : pixels) {
            int red = (pixel >>> 16) & 255, green = (pixel >>> 8) & 255, blue = pixel & 255;
            if (red != green || green != blue) {
                color = true;
                break;
            }
        }
        if (!color) return null;
        var image = new WritableImage(bounds.width, bounds.height);
        image.getPixelWriter().setPixels(0, 0, bounds.width, bounds.height,
                PixelFormat.getIntArgbPreInstance(), pixels, 0, bounds.width);
        return image;
    }
}
