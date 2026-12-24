package dk.xam.ghostty.swing;

import dk.xam.ghostty.vt.ImagePlacement;
import dk.xam.ghostty.vt.KittyGraphics;
import dk.xam.ghostty.vt.KittyImage;
import dk.xam.ghostty.vt.RenderState;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

import static dk.xam.ghostty.vt.ImagePlacement.ImageLayer.ABOVE_TEXT;
import static dk.xam.ghostty.vt.ImagePlacement.KittyPlacementKind.FIXED;
import static dk.xam.ghostty.vt.ImagePlacement.KittyPlacementKind.VIRTUAL;

/** Overlay independent of text damage. Keep one raster per visible image, not per placeholder run. */
final class KittyImages {
    private record Texture(long generation, BufferedImage image) {}
    private Map<Integer, Texture> textures = Map.of();
    private final ArrayList<ImagePlacement> placements = new ArrayList<>();
    private long generation;

    void clear() {
        generation = 0;
        placements.clear();
        textures = Map.of();
    }

    void paint(Graphics2D target, RenderState state, int width, int height) {
        long current = state.imagePlacementsGeneration();
        if (current != generation) {
            refresh(state);
            generation = current;
        }
        if (placements.isEmpty()) return;
        int cw = state.cellWidthPx(), ch = state.cellHeightPx();
        if (cw == 0) cw = width;
        if (ch == 0) ch = height;
        var g = (Graphics2D) target.create();
        try {
            g.clipRect(0, 0, width * state.columns(), height * state.rows());
            g.scale((double) width / cw, (double) height / ch);
            for (var p : placements) {
                var texture = textures.get(p.imageId());
                if (texture == null) continue;
                int x = p.viewportColumn() * cw + p.cellOffsetX();
                int y = p.viewportRow() * ch + p.cellOffsetY();
                // Filtering virtual strips can bleed pixels from the next placeholder row.
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, p.kittyKind() == VIRTUAL
                        ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(texture.image(), x, y, x + p.pixelWidth(), y + p.pixelHeight(),
                        p.sourceX(), p.sourceY(), p.sourceX() + p.sourceWidth(), p.sourceY() + p.sourceHeight(), null);
            }
        } finally {
            g.dispose();
        }
    }

    private void refresh(RenderState state) {
        placements.clear();
        state.forEachImage(p -> {
            if (p.isKitty() && (p.kittyKind() == VIRTUAL || (p.kittyKind() == FIXED && p.layer() == ABOVE_TEXT)))
                placements.add(p);
        });
        placements.sort(Comparator.comparingInt(ImagePlacement::z));
        var visible = new HashMap<Integer, Texture>();
        for (var p : placements) {
            int id = p.imageId();
            if (visible.containsKey(id)) continue;
            var cached = textures.get(id);
            if (cached != null && cached.generation() == p.imageGeneration()) visible.put(id, cached);
            else upload(state.terminal().graphics(), p, visible);
        }
        textures = visible;
    }

    private static void upload(KittyGraphics storage, ImagePlacement p, Map<Integer, Texture> visible) {
        int id = p.imageId();
        storage.withPixels(id, pixels -> {
            var image = storage.image(id).orElseThrow();
            // PTY output may have replaced this image since the render-state capture.
            if (image.generation() != p.imageGeneration()) return;
            boolean rgb = image.format() == KittyImage.PixelFormat.RGB;
            if (!rgb && image.format() != KittyImage.PixelFormat.RGBA) return;
            var raster = new BufferedImage(image.width(), image.height(), BufferedImage.TYPE_INT_ARGB);
            var argb = ((DataBufferInt) raster.getRaster().getDataBuffer()).getData();
            var bytes = pixels.asByteBuffer();
            for (int i = 0; i < argb.length; i++) {
                if (rgb) {
                    int r = bytes.get() & 255, g = bytes.get() & 255, b = bytes.get() & 255;
                    argb[i] = 0xff000000 | r << 16 | g << 8 | b;
                } else {
                    argb[i] = Integer.rotateRight(bytes.getInt(), 8);
                }
            }
            visible.put(id, new Texture(image.generation(), raster));
        });
    }
}
