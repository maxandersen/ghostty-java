package dk.xam.ghostty.swing;

import dk.xam.ghostty.vt.GhosttyTerminal;
import org.junit.jupiter.api.Test;

import java.awt.Font;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KittyImagesTest {
    @Test void compositesInZOrderAndTracksReplacementAndDeletion() {
        var image = new BufferedImage(200, 120, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try (var t = GhosttyTerminal.create(8, 4); var state = t.createRenderState()) {
            var renderer = new TerminalRenderer(state, g.getFontMetrics(new Font(Font.MONOSPACED, Font.PLAIN, 16)));
            int w = renderer.width, h = renderer.height;
            t.resize(8, 4, w * 2, h * 2);
            t.graphics().setStorageLimit(1024 * 1024);
            t.write("\033[?25l\033[2;2H");
            renderer.paint(g);
            int bg = image.getRGB(w, h);
            String put = "\033_Ga=T,p=1,C=1,q=2,c=2,r=1,s=1,v=1,";
            t.write(put + "i=1,z=2,f=32;AAD/gA==\033\\" + put + "i=2,z=1,f=24;/wAA\033\\");
            renderer.paint(g);
            assertEquals(0xff7f0080, image.getRGB(2 * w, h));
            assertEquals(bg, image.getRGB(3 * w, h));
            renderer.paint(g);
            assertEquals(0xff7f0080, image.getRGB(2 * w, h));
            t.write(put + "i=1,z=2,f=32;AP8A/w==\033\\");
            renderer.paint(g);
            assertEquals(0xff00ff00, image.getRGB(2 * w, h));
            t.write("\033_Ga=d,d=A\033\\");
            renderer.paint(g);
            assertEquals(bg, image.getRGB(2 * w, h));

            // A 2x2 source at double pixel density occupies one logical pixel, not a cell.
            t.write("\033[1;1H\033_Ga=T,i=3,s=2,v=2,f=24,X=4,Y=6;/wAA/wAA/wAA/wAA\033\\");
            renderer.paint(g);
            assertEquals(bg, image.getRGB(1, 3));
            assertEquals(0xffff0000, image.getRGB(2, 3));
            assertEquals(bg, image.getRGB(3, 3));
        } finally {
            g.dispose();
        }
    }

    @Test void synchronizedReplacementKeepsTheLastCompleteImageAcrossRepaints() {
        var image = new BufferedImage(200, 120, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try (var t = GhosttyTerminal.create(8, 4); var state = t.createRenderState()) {
            var renderer = new TerminalRenderer(state, g.getFontMetrics());
            t.resize(8, 4, renderer.width, renderer.height);
            t.graphics().setStorageLimit(1024 * 1024);
            String put = "\033_Ga=T,i=42,C=1,q=2,c=2,r=1,s=1,v=1,f=24;";
            t.write("\033[?25l" + put + "/wAA\033\\");
            renderer.paint(g);
            assertEquals(0xffff0000, image.getRGB(1, 1));

            // Shootout deletes the previous image before streaming the next one over the PTY.
            t.write("\033[?2026h\033_Ga=d,d=I,i=42,q=2\033\\");
            g.clearRect(0, 0, image.getWidth(), image.getHeight());
            renderer.paint(g);
            assertEquals(0xffff0000, image.getRGB(1, 1));
            t.write(put + "AAD/\033\\");
            renderer.paint(g);
            assertEquals(0xffff0000, image.getRGB(1, 1));
            t.write("\033[?2026l");
            renderer.paint(g);
            assertEquals(0xff0000ff, image.getRGB(1, 1));
        } finally {
            g.dispose();
        }
    }

    @Test void virtualStripsFollowPlaceholderRowsWhenScrolling() {
        var image = new BufferedImage(200, 120, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try (var t = GhosttyTerminal.create(8, 4); var state = t.createRenderState()) {
            var renderer = new TerminalRenderer(state, g.getFontMetrics(new Font(Font.MONOSPACED, Font.PLAIN, 16)));
            int w = renderer.width, h = renderer.height;
            t.resize(8, 4, w, h);
            t.graphics().setStorageLimit(1024 * 1024);
            t.write("\033[?25l\033_Ga=T,U=1,i=42,p=7,c=2,r=2,s=1,v=2,f=24;/wAAAAD/\033\\");
            String marker = Character.toString(0x10eeee);
            t.write("\033[38;2;0;0;42;58;2;0;0;7m\033[2;2H" + marker + "\u0305\u0305" + marker
                    + "\033[3;2H" + marker + "\u030d\u0305" + marker + "\033[0m");
            renderer.paint(g);
            // Ghostty centers the image; font metrics can leave padding at row edges.
            assertEquals(0xffff0000, image.getRGB(2 * w, h + h / 2));
            assertEquals(0xff0000ff, image.getRGB(2 * w, 2 * h + h / 2));
            t.write("\033[S");
            renderer.paint(g);
            assertEquals(0xff0000ff, image.getRGB(2 * w, h + h / 2));
            assertEquals(image.getRGB(0, 0), image.getRGB(2 * w, 2 * h + h / 2));
        } finally {
            g.dispose();
        }
    }
}
