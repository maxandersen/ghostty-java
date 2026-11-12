package io.github.maxandersen.ghosttyvt;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.function.Consumer;

import static io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * Owned copy of one image placement captured by {@link RenderState#update()}
 * ({@code GHOSTTY_RENDER_STATE_IMAGE_DATA_*}). This is render-placement state: where and how to
 * draw. Pixels live in the image storage ({@link KittyGraphics}); use {@link #imageId()} +
 * {@link #imageGeneration()} as a texture cache key. Placements arrive unsorted: sort by
 * {@link #layer()} then {@link #z()} before drawing.
 *
 * @param protocol         image protocol ({@code 0} = Kitty)
 * @param kittyPlacementId Kitty placement id, 0 if none
 * @param kittyKind        VIRTUAL, RELATIVE or FIXED (Kitty only)
 */
public record ImagePlacement(int protocol, int imageId, long imageGeneration, ImageLayer layer, int z,
                             int viewportColumn, int viewportRow, int gridColumns, int gridRows,
                             int cellOffsetX, int cellOffsetY, int pixelWidth, int pixelHeight,
                             int sourceX, int sourceY, int sourceWidth, int sourceHeight,
                             int kittyPlacementId, KittyPlacementKind kittyKind) {

    public enum ImageLayer { BELOW_BACKGROUND, BELOW_TEXT, ABOVE_TEXT }

    public enum KittyPlacementKind { VIRTUAL, RELATIVE, FIXED, NONE }

    public boolean isKitty() {
        return protocol == GHOSTTY_IMAGE_PROTOCOL_KITTY();
    }

    static void forEach(RenderState rs, MemorySegment state, Consumer<ImagePlacement> visitor) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment ref = a.allocate(C_POINTER);
            GhosttyException.check(ghostty_render_state_image_iterator_new(MemorySegment.NULL, ref),
                    "ghostty_render_state_image_iterator_new");
            MemorySegment it = ref.get(C_POINTER, 0);
            try {
                GhosttyException.check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_IMAGE_ITERATOR(), ref),
                        "ghostty_render_state_get(IMAGE_ITERATOR)");
                MemorySegment v = a.allocate(8, 8);
                long gen = rs.generation;
                while (ghostty_render_state_image_iterator_next(it)) {
                    ImagePlacement p = new ImagePlacement(
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_PROTOCOL(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_IMAGE_ID(), 0),
                            i64(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_IMAGE_GENERATION()),
                            ImageLayer.values()[Math.min(2, i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_LAYER(), 2))],
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_Z(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_VIEWPORT_COL(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_VIEWPORT_ROW(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_GRID_COLS(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_GRID_ROWS(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_CELL_OFFSET_X(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_CELL_OFFSET_Y(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_PIXEL_WIDTH(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_PIXEL_HEIGHT(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_X(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_Y(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_WIDTH(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_SOURCE_HEIGHT(), 0),
                            i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_KITTY_PLACEMENT_ID(), 0),
                            kind(i32(it, v, GHOSTTY_RENDER_STATE_IMAGE_DATA_KITTY_KIND(), -1)));
                    visitor.accept(p);
                    rs.checkGeneration(gen);
                }
            } finally {
                ghostty_render_state_image_iterator_free(it);
            }
        }
    }

    private static KittyPlacementKind kind(int k) {
        return k >= 0 && k < 3 ? KittyPlacementKind.values()[k] : KittyPlacementKind.NONE;
    }

    private static int i32(MemorySegment it, MemorySegment v, int key, int noValue) {
        v.set(JAVA_LONG, 0, 0);
        int r = ghostty_render_state_image_get(it, key, v);
        if (r == GHOSTTY_NO_VALUE()) return noValue;
        GhosttyException.check(r, "ghostty_render_state_image_get(" + key + ")");
        return v.get(JAVA_INT, 0);
    }

    private static long i64(MemorySegment it, MemorySegment v, int key) {
        v.set(JAVA_LONG, 0, 0);
        int r = ghostty_render_state_image_get(it, key, v);
        if (r == GHOSTTY_NO_VALUE()) return 0;
        GhosttyException.check(r, "ghostty_render_state_image_get(" + key + ")");
        return v.get(JAVA_LONG, 0);
    }
}
