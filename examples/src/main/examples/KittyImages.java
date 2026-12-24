//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-vt:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.ImagePlacement;
import dk.xam.ghostty.vt.KittyGraphics;
import dk.xam.ghostty.vt.RenderState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;

/**
 * Kitty graphics without a UI: images arrive through the VT stream, the render state says where
 * to draw them, the image storage lends decoded pixels, and animation is driven by ticks.
 * Adapted from upstream example/c-vt-kitty-graphics. No image decoding happens in Java.
 */
public class KittyImages {
    public static void main(String[] args) {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24);
             RenderState r = t.createRenderState()) {
            t.resize(80, 24, 8, 16);                        // image sizes depend on the cell size
            KittyGraphics g = t.graphics();
            g.setStorageLimit(64L * 1024 * 1024);             // enables Kitty graphics
            t.effects().onWritePty(b -> System.out.println("  reply: " + new String(b).replace("\u001b", "ESC")));

            t.write("\u001b[3;5H");
            // 2x1 RGBA image (red, green), id 7, displayed at the cursor; q=0 asks for a reply
            t.write("\u001b_Ga=T,f=32,i=7,s=2,v=1;/wAA/wD/AP8=\u001b\\");
            // animated 1x1 image id 2: red frame then blue frame, looping
            t.write("\u001b[6;10H\u001b_Ga=T,f=32,i=2,s=1,v=1,q=2;/wAA/w==\u001b\\"
                    + "\u001b_Ga=f,f=32,i=2,s=1,v=1,z=40,q=2;AAD//w==\u001b\\"
                    + "\u001b_Ga=a,i=2,r=1,z=30,q=2\u001b\\"
                    + "\u001b_Ga=a,i=2,s=3,q=2\u001b\\");

            r.update();
            List<ImagePlacement> ps = new ArrayList<>();
            r.forEachImage(ps::add);
            ps.sort(Comparator.comparing(ImagePlacement::layer).thenComparingInt(ImagePlacement::z)); // draw order
            System.out.println("placements (generation " + r.imagePlacementsGeneration() + "):");
            for (ImagePlacement p : ps) {
                System.out.printf("  image %d gen %d %s at cell (%d,%d) %dx%d cells, %dx%d px, layer %s z %d%n",
                        p.imageId(), p.imageGeneration(), p.kittyKind(), p.viewportColumn(), p.viewportRow(),
                        p.gridColumns(), p.gridRows(), p.pixelWidth(), p.pixelHeight(), p.layer(), p.z());
                g.withPixels(p.imageId(), px -> System.out.printf("    pixels: %d bytes, first RGBA = %d,%d,%d,%d (borrowed, zero-copy)%n",
                        px.byteSize(), px.get(JAVA_BYTE, 0) & 0xff, px.get(JAVA_BYTE, 1) & 0xff,
                        px.get(JAVA_BYTE, 2) & 0xff, px.get(JAVA_BYTE, 3) & 0xff));
            }

            System.out.println("animation (fake clock):");
            long now = 0;
            for (int i = 0; i < 4; i++) {
                OptionalLong next = g.tickAnimations(now);
                var img = g.image(2).orElseThrow();
                byte[] px = g.copyPixels(2).orElseThrow();             // owned copy: outlives mutation
                System.out.printf("  t=%3d ms: image 2 generation %d rgba=%d,%d,%d,%d next=%s%n", now, img.generation(),
                        px[0] & 0xff, px[1] & 0xff, px[2] & 0xff, px[3] & 0xff,
                        next.isPresent() ? next.getAsLong() + " ms" : "none");
                if (next.isEmpty()) break;
                now = Math.max(now + 8, next.getAsLong());
            }
            System.out.println("storage generation: " + g.storageGeneration());
        }
    }
}
