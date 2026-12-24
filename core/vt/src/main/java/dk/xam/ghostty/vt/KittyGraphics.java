package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.GhosttyLibrary;
import dk.xam.ghostty.vt.ffm.generated.GhosttyString;
import dk.xam.ghostty.vt.ffm.generated.GhosttySysDecodePngFn;
import dk.xam.ghostty.vt.ffm.generated.GhosttySysImage;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * Kitty graphics image storage ({@code kitty_graphics.h}).
 *
 * <p><b>Two generations, two meanings.</b> {@link #storageGeneration()} changes when images are
 * sent, placed or deleted. {@link KittyImage#generation()} changes when one image's pixels change
 * (including animation frames). Placement layout changes are reported by
 * {@link RenderState#imagePlacementsGeneration()}.
 *
 * <p><b>Pixel lifetime.</b> Native image handles and pixel pointers are borrowed until the next
 * mutating terminal call (write, reset, resize, animation tick). This class never hands out such a
 * pointer beyond a scope: {@link #withPixels} lends a read-only segment only for the duration of
 * the callback while holding the terminal lock; {@link #copyPixels} returns an owned copy.
 *
 * <p>Graphics are off until a storage limit is set ({@link #setStorageLimit(long)}). PNG payloads
 * require a host decoder installed via {@link #installPngDecoder}. Raw RGB/RGBA (f=24/32) and
 * zlib-compressed payloads work without one.
 */
public final class KittyGraphics {
    /** Straight (not premultiplied) 8-bit RGBA, top row first, without padding. */
    public record DecodedPng(int width, int height, byte[] rgba) {}

    /** Called synchronously on the writing thread. Do not re-enter the terminal. */
    @FunctionalInterface
    public interface PngDecoder {
        /** Return null or throw to reject an invalid or oversized image. */
        DecodedPng decode(byte[] png) throws Exception;
    }

    private static PngDecoder installed;

    /**
     * Install once at startup, before other threads use libghostty. The native hook is
     * process-wide, not per terminal. Encoded input is limited to 64 MiB. The decoder must be
     * thread-safe and bound its own allocations before decoding untrusted dimensions.
     */
    public static synchronized void installPngDecoder(PngDecoder decoder) {
        java.util.Objects.requireNonNull(decoder);
        if (installed == decoder) return;
        if (installed != null) throw new IllegalStateException("PNG decoder already installed");
        GhosttyLibrary.load();
        var stub = GhosttySysDecodePngFn.allocate(
                (_, allocator, data, length, out) -> decode(decoder, allocator, data, length, out),
                Arena.global());
        GhosttyException.check(ghostty_sys_set(GHOSTTY_SYS_OPT_DECODE_PNG(), stub),
                "ghostty_sys_set(DECODE_PNG)");
        installed = decoder;
    }

    private static boolean decode(PngDecoder decoder, MemorySegment allocator, MemorySegment data,
                                  long length, MemorySegment out) {
        try {
            if (length <= 0 || length > 64L * 1024 * 1024) return false;
            var image = decoder.decode(data.reinterpret(length).toArray(JAVA_BYTE));
            if (image == null || image.width <= 0 || image.height <= 0) return false;
            int size = image.rgba.length;
            if (size % 4 != 0 || (long) image.width * image.height != size / 4) return false;
            var result = out.reinterpret(GhosttySysImage.sizeof());
            GhosttySysImage.width(result, image.width);
            GhosttySysImage.height(result, image.height);
            GhosttySysImage.data_len(result, size);
            var pixels = ghostty_alloc(allocator, size);
            if (pixels.address() == 0) return false;
            try {
                MemorySegment.copy(image.rgba, 0, pixels.reinterpret(size), JAVA_BYTE, 0, size);
                GhosttySysImage.data(result, pixels);
                return true; // libghostty owns the allocation from here
            } catch (Throwable failure) {
                ghostty_free(allocator, pixels, size);
                throw failure;
            }
        } catch (Throwable failure) {
            return false; // No exception may escape an FFM upcall.
        }
    }

    private final GhosttyTerminal t;

    KittyGraphics(GhosttyTerminal t) {
        this.t = t;
    }

    /** Enables Kitty graphics with a storage limit in bytes; 0 disables and deletes all images. */
    public void setStorageLimit(long bytes) {
        if (bytes < 0) throw new IllegalArgumentException("negative limit");
        t.enterMutating("setStorageLimit");
        try (Arena a = Arena.ofConfined()) {
            MemorySegment v = a.allocateFrom(JAVA_LONG, bytes);
            GhosttyException.check(ghostty_terminal_set(t.handle(), GHOSTTY_TERMINAL_OPT_KITTY_IMAGE_STORAGE_LIMIT(), v),
                    "ghostty_terminal_set(KITTY_IMAGE_STORAGE_LIMIT)");
        } finally {
            t.exit();
        }
    }

    /** Changes when images are sent, placed or deleted (not when they only move). */
    public long storageGeneration() {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment g = storage(a);
            MemorySegment out = a.allocate(JAVA_LONG);
            GhosttyException.check(ghostty_kitty_graphics_get(g, GHOSTTY_KITTY_GRAPHICS_DATA_GENERATION(), out),
                    "ghostty_kitty_graphics_get(GENERATION)");
            return out.get(JAVA_LONG, 0);
        } finally {
            t.exit();
        }
    }

    /**
     * Advances playing animations to the frame due at {@code nowMs} (any monotonic clock, used
     * consistently). Call once per frame you prepare. Invalidates borrowed image data.
     *
     * @return absolute time (same clock) of the next frame, or empty if nothing is playing
     */
    public OptionalLong tickAnimations(long nowMs) {
        t.enterMutating("tickAnimations");
        try (Arena a = Arena.ofConfined()) {
            MemorySegment g = storage(a);
            MemorySegment next = a.allocate(JAVA_LONG);
            int r = ghostty_kitty_graphics_animation_tick(g, nowMs, next);
            if (r == GHOSTTY_NO_VALUE()) return OptionalLong.empty();
            GhosttyException.check(r, "ghostty_kitty_graphics_animation_tick");
            return OptionalLong.of(next.get(JAVA_LONG, 0));
        } finally {
            t.exit();
        }
    }

    /** Owned metadata of image {@code id}, if stored. */
    public Optional<KittyImage> image(int id) {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment img = ghostty_kitty_graphics_image(storage(a), id);
            if (img.equals(MemorySegment.NULL)) return Optional.empty();
            MemorySegment v = a.allocate(16, 8);
            MemorySegment px = GhosttyString.allocate(a);
            GhosttyException.check(ghostty_kitty_graphics_image_get(img, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_PIXELS(), px),
                    "ghostty_kitty_graphics_image_get(PIXELS)");
            return Optional.of(new KittyImage(
                    u32(img, v, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_ID()),
                    u32(img, v, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_NUMBER()),
                    u32(img, v, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_WIDTH()),
                    u32(img, v, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_HEIGHT()),
                    KittyImage.PixelFormat.values()[u32(img, v, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_FORMAT())],
                    u64(img, v, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_GENERATION()),
                    GhosttyString.len(px)));
        } finally {
            t.exit();
        }
    }

    /**
     * Lends the decoded pixels of image {@code id} (current animation frame) as a read-only segment,
     * valid <em>only</em> inside {@code action}. Zero-copy: suitable for a texture upload. The
     * terminal lock is held during the call; do not write to the terminal from {@code action}.
     *
     * @return false if the image does not exist
     */
    public boolean withPixels(int id, Consumer<MemorySegment> action) {
        t.enter();
        t.callbackDepth++; // forbid mutation from inside the action
        try (Arena scope = Arena.ofConfined(); Arena a = Arena.ofConfined()) {
            MemorySegment img = ghostty_kitty_graphics_image(storage(a), id);
            if (img.equals(MemorySegment.NULL)) return false;
            MemorySegment px = GhosttyString.allocate(a);
            GhosttyException.check(ghostty_kitty_graphics_image_get(img, GHOSTTY_KITTY_GRAPHICS_IMAGE_DATA_PIXELS(), px),
                    "ghostty_kitty_graphics_image_get(PIXELS)");
            // Bound the borrowed pointer to `scope`, which closes when this method returns, so a
            // leaked segment fails with IllegalStateException instead of reading freed memory.
            MemorySegment pixels = GhosttyString.ptr(px).reinterpret(GhosttyString.len(px), scope, null).asReadOnly();
            action.accept(pixels);
            return true;
        } finally {
            t.callbackDepth--;
            t.exit();
        }
    }

    /** Owned copy of the pixels of image {@code id} (current frame), if stored. */
    public Optional<byte[]> copyPixels(int id) {
        byte[][] out = new byte[1][];
        return withPixels(id, seg -> out[0] = seg.toArray(JAVA_BYTE)) ? Optional.of(out[0]) : Optional.empty();
    }

    /** Must hold the lock. The storage handle is borrowed until the next mutation. */
    private MemorySegment storage(Arena a) {
        MemorySegment out = a.allocate(C_POINTER);
        int r = ghostty_terminal_get(t.handle(), GHOSTTY_TERMINAL_DATA_KITTY_GRAPHICS(), out);
        GhosttyException.check(r, "ghostty_terminal_get(KITTY_GRAPHICS)");
        return out.get(C_POINTER, 0);
    }

    private static int u32(MemorySegment img, MemorySegment v, int key) {
        v.set(JAVA_LONG, 0, 0);
        GhosttyException.check(ghostty_kitty_graphics_image_get(img, key, v), "ghostty_kitty_graphics_image_get(" + key + ")");
        return v.get(JAVA_INT, 0);
    }

    private static long u64(MemorySegment img, MemorySegment v, int key) {
        v.set(JAVA_LONG, 0, 0);
        GhosttyException.check(ghostty_kitty_graphics_image_get(img, key, v), "ghostty_kitty_graphics_image_get(" + key + ")");
        return v.get(JAVA_LONG, 0);
    }
}
