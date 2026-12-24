package dk.xam.ghostty.tamboui;

import dev.tamboui.layout.Rect;
import dev.tamboui.terminal.Backend;
import dk.xam.ghostty.vt.ImagePlacement;
import dk.xam.ghostty.vt.KittyGraphics;
import dk.xam.ghostty.vt.RenderState;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One view's Kitty images on a graphics-capable outer terminal. After the text draw,
 * call {@link TerminalWidget#presentImages(KittyOverlay)}, then flush the backend.
 * Clear when hidden and close before the backend. Never forwards child commands or IDs.
 */
public final class KittyOverlay implements AutoCloseable {
    @FunctionalInterface interface Output { void write(String data) throws IOException; }
    private static final AtomicInteger IDS = new AtomicInteger(ThreadLocalRandom.current().nextInt(1, 1 << 30));
    private record Upload(int image, long generation) {}
    private final Map<Upload, Integer> uploaded = new HashMap<>();
    private final Output out;
    private long generation = -1;
    private Rect origin, clip;

    /** Create an independent image namespace for one terminal pane. */
    public KittyOverlay(Backend backend) {
        this(backend::writeRaw);
    }

    KittyOverlay(Output out) {
        this.out = out;
    }

    @Override public void close() throws IOException {
        clear();
    }

    /** Remove this pane's images, leaving other panes alone. */
    public void clear() throws IOException {
        for (int id : uploaded.values()) delete(id, true);
        uploaded.clear();
        generation = -1;
    }

    void present(RenderState state, Rect area, Rect visible) throws IOException {
        long next = state.imagePlacementsGeneration();
        if (generation == next && area.equals(origin) && visible.equals(clip)) return;
        var placements = new ArrayList<ImagePlacement>();
        state.forEachImage(p -> {
            if (!p.isKitty()) return;
            if (p.kittyKind() == ImagePlacement.KittyPlacementKind.VIRTUAL ||
                    (p.kittyKind() == ImagePlacement.KittyPlacementKind.FIXED && p.layer() == ImagePlacement.ImageLayer.ABOVE_TEXT)) {
                placements.add(p);
            }
        });
        placements.sort(Comparator.comparingInt(ImagePlacement::z));
        var used = new HashMap<Upload, Integer>();
        if (!placements.isEmpty()) out.write("\0337"); // preserve the host cursor
        try {
            for (var p : placements) {
                int x = area.x() + p.viewportColumn(), y = area.y() + p.viewportRow();
                int cols = p.gridColumns(), rows = p.gridRows();
                int left = Math.max(x, visible.left()), top = Math.max(y, visible.top());
                int right = Math.min(x + cols, visible.right()), bottom = Math.min(y + rows, visible.bottom());
                if (right <= left || bottom <= top || p.sourceWidth() <= 0 || p.sourceHeight() <= 0) continue;
                var key = new Upload(p.imageId(), p.imageGeneration());
                Integer id = used.get(key);
                if (id == null) {
                    id = uploaded.get(key);
                    if (id == null) {
                        id = upload(state.terminal().graphics(), key);
                        if (id == null) continue;
                        uploaded.put(key, id);
                    } else {
                        delete(id, false); // keep the pixels when scrolling or moving a pane
                    }
                    used.put(key, id);
                }
                int sx = (int) ((long) (left - x) * p.sourceWidth() / cols);
                int sy = (int) ((long) (top - y) * p.sourceHeight() / rows);
                int w = (int) Math.ceilDiv((long) (right - x) * p.sourceWidth(), cols) - sx;
                int h = (int) Math.ceilDiv((long) (bottom - y) * p.sourceHeight(), rows) - sy;
                out.write("\033[" + (top + 1) + ";" + (left + 1) + "H\033_Ga=p,q=2,C=1,i=" + id
                        + ",x=" + (p.sourceX() + sx) + ",y=" + (p.sourceY() + sy) + ",w=" + w + ",h=" + h
                        + ",c=" + (right - left) + ",r=" + (bottom - top) + ",z=" + Math.max(0, p.z()) + "\033\\");
            }
        } finally {
            if (!placements.isEmpty()) out.write("\0338");
        }
        for (var entry : uploaded.entrySet()) {
            if (!used.containsKey(entry.getKey())) delete(entry.getValue(), true);
        }
        uploaded.keySet().retainAll(used.keySet());
        origin = area;
        clip = visible;
        generation = next;
    }

    private Integer upload(KittyGraphics storage, Upload key) throws IOException {
        var image = storage.image(key.image()).orElse(null);
        if (image == null || image.generation() != key.generation()) return null;
        int bytes = image.format().bytesPerPixel;
        if (bytes != 3 && bytes != 4) return null;
        // Copy before writing to the backend: never block PTY updates under the native pixel lock.
        byte[] pixels = storage.copyPixels(key.image()).orElse(null);
        if (pixels == null || storage.image(key.image()).filter(image::equals).isEmpty()) return null;
        int id = IDS.getAndIncrement();
        String header = "a=t,i=" + id + ",f=" + (bytes * 8) + ",s=" + image.width() + ",v=" + image.height() + ",";
        for (int offset = 0; offset < pixels.length; offset += 3072) {
            int end = Math.min(offset + 3072, pixels.length);
            String payload = Base64.getEncoder().encodeToString(Arrays.copyOfRange(pixels, offset, end));
            out.write("\033_G" + header + "q=2,m=" + (end < pixels.length ? 1 : 0) + ";" + payload + "\033\\");
            header = "";
        }
        return id;
    }

    private void delete(int id, boolean free) throws IOException {
        out.write("\033_Ga=d,q=2,d=" + (free ? "I" : "i") + ",i=" + id + "\033\\");
    }
}
