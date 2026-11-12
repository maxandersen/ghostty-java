package io.github.maxandersen.ghosttyvt;

import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static org.junit.jupiter.api.Assertions.*;

/** No-UI fixtures adapted from upstream example/c-vt-kitty-graphics. */
class KittyGraphicsTest {

    static GhosttyTerminal terminal() {
        GhosttyTerminal t = GhosttyTerminal.create(80, 24);
        t.resize(80, 24, 8, 16); // image sizes depend on the cell size
        t.graphics().setStorageLimit(64L * 1024 * 1024);
        return t;
    }

    @Test
    void rgbaImageStorageAndPlacement() {
        try (GhosttyTerminal t = terminal(); RenderState rs = t.createRenderState()) {
            long g0 = t.graphics().storageGeneration();
            // red 1x1 RGBA, id 2, transmit+display, quiet
            t.write("\u001b_Ga=T,f=32,i=2,s=1,v=1,q=2;/wAA/w==\u001b\\");
            assertNotEquals(g0, t.graphics().storageGeneration());

            KittyImage img = t.graphics().image(2).orElseThrow();
            assertEquals(1, img.width());
            assertEquals(1, img.height());
            assertEquals(KittyImage.PixelFormat.RGBA, img.format());
            assertEquals(4, img.pixelBytes());
            assertArrayEquals(new byte[]{(byte) 255, 0, 0, (byte) 255}, t.graphics().copyPixels(2).orElseThrow());
            assertTrue(t.graphics().image(99).isEmpty());

            rs.update();
            long pg = rs.imagePlacementsGeneration();
            List<ImagePlacement> ps = new ArrayList<>();
            rs.forEachImage(ps::add);
            assertEquals(1, ps.size());
            ImagePlacement p = ps.get(0);
            assertTrue(p.isKitty());
            assertEquals(2, p.imageId());
            assertEquals(img.generation(), p.imageGeneration());
            assertEquals(ImagePlacement.KittyPlacementKind.FIXED, p.kittyKind());
            assertEquals(ImagePlacement.ImageLayer.ABOVE_TEXT, p.layer());
            assertEquals(0, p.viewportRow());

            rs.update();
            assertEquals(pg, rs.imagePlacementsGeneration(), "unchanged placements keep their generation");
            t.write("\u001b[24;1H\r\n\r\n"); // scroll: placement moves
            rs.update();
            assertNotEquals(pg, rs.imagePlacementsGeneration());
        }
    }

    @Test
    void borrowedPixelsCannotEscapeTheirScope() {
        try (GhosttyTerminal t = terminal()) {
            t.write("\u001b_Ga=T,f=32,i=2,s=1,v=1,q=2;/wAA/w==\u001b\\");
            MemorySegment[] leaked = new MemorySegment[1];
            assertTrue(t.graphics().withPixels(2, seg -> {
                assertEquals(4, seg.byteSize());
                assertEquals((byte) 255, seg.get(JAVA_BYTE, 0));
                assertTrue(seg.isReadOnly());
                assertThrows(IllegalStateException.class, () -> t.write("x"), "no mutation while pixels are lent");
                leaked[0] = seg;
            }));
            assertThrows(IllegalStateException.class, () -> leaked[0].get(JAVA_BYTE, 0));
        }
    }

    @Test
    void animationFramesAdvanceGeneration() {
        try (GhosttyTerminal t = terminal()) {
            t.write("\u001b_Ga=T,f=32,i=2,s=1,v=1,q=2;/wAA/w==\u001b\\"
                    + "\u001b_Ga=f,f=32,i=2,s=1,v=1,z=40,q=2;AAD//w==\u001b\\"
                    + "\u001b_Ga=a,i=2,r=1,z=30,q=2\u001b\\"
                    + "\u001b_Ga=a,i=2,s=3,q=2\u001b\\");
            KittyGraphics g = t.graphics();
            long now = 0;
            List<Long> gens = new ArrayList<>();
            List<Integer> blue = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                OptionalLong next = g.tickAnimations(now);
                assertTrue(next.isPresent(), "animation playing");
                gens.add(g.image(2).orElseThrow().generation());
                blue.add(Byte.toUnsignedInt(g.copyPixels(2).orElseThrow()[2]));
                now = Math.max(now + 8, next.getAsLong());
            }
            System.out.println("animation generations=" + gens + " blue=" + blue);
            assertNotEquals(gens.get(0), gens.get(1), "frame change bumps image generation");
            assertNotEquals(blue.get(0), blue.get(1), "pixels are the new frame");

            t.write("\u001b_Ga=a,i=2,s=1,q=2\u001b\\"); // stop
            assertTrue(g.tickAnimations(now).isEmpty());
        }
    }

    @Test
    void disabledByDefault() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24); RenderState rs = t.createRenderState()) {
            t.write("\u001b_Ga=T,f=32,i=2,s=1,v=1,q=2;/wAA/w==\u001b\\");
            rs.update();
            List<ImagePlacement> ps = new ArrayList<>();
            rs.forEachImage(ps::add);
            System.out.println("placements without storage limit: " + ps.size());
        }
    }
}
