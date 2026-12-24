package dk.xam.ghostty.tamboui;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.ImagePlacement;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class KittyOverlayTest {
    private static GhosttyTerminal terminal() {
        var terminal = GhosttyTerminal.create(40, 12);
        terminal.resize(40, 12, 8, 16);
        terminal.graphics().setStorageLimit(1 << 20);
        return terminal;
    }

    private static List<ImagePlacement> placements(GhosttyTerminal terminal) {
        try (var state = terminal.createRenderState()) {
            state.update();
            var result = new ArrayList<ImagePlacement>();
            state.forEachImage(result::add);
            return result;
        }
    }

    @Test void sameChildIdInTwoPanesStaysIndependentWhenMovedHiddenOrDeleted() throws IOException {
        try (var host = terminal(); var left = terminal(); var right = terminal();
             var a = new TerminalWidget(left); var b = new TerminalWidget(right);
             var first = new KittyOverlay(host::write); var second = new KittyOverlay(host::write)) {
            var buffer = Buffer.empty(Rect.of(40, 12));
            host.write("\033[9;8H");
            left.write("\033_Ga=T,i=7,f=24,s=1,v=1,c=3,r=2;/wAA\033\\");
            right.write("\033_Ga=T,i=7,f=24,s=1,v=1,c=3,r=2;AAD/\033\\");
            a.render(new Rect(1, 1, 16, 8), buffer);
            b.render(new Rect(20, 1, 16, 8), buffer);
            a.presentImages(first);
            b.presentImages(second);
            var pair = placements(host);
            assertEquals(2, pair.size());
            var red = pair.stream().filter(p -> p.viewportColumn() == 1).findFirst().orElseThrow();
            var blue = pair.stream().filter(p -> p.viewportColumn() == 20).findFirst().orElseThrow();
            assertNotEquals(red.imageId(), blue.imageId());
            assertArrayEquals(new byte[]{-1, 0, 0}, host.graphics().copyPixels(red.imageId()).orElseThrow());
            assertArrayEquals(new byte[]{0, 0, -1}, host.graphics().copyPixels(blue.imageId()).orElseThrow());
            assertEquals(7, host.cursorX());
            assertEquals(8, host.cursorY());

            first.clear();
            b.render(new Rect(3, 4, 30, 8), buffer);
            b.presentImages(second);
            var moved = placements(host);
            assertEquals(1, moved.size());
            assertEquals(3, moved.getFirst().viewportColumn());
            assertEquals(4, moved.getFirst().viewportRow());
            assertEquals(blue.imageId(), moved.getFirst().imageId());
            assertTrue(host.graphics().image(red.imageId()).isEmpty());
            right.write("\033_Ga=d,d=A\033\\");
            b.render(buffer.area(), buffer);
            b.presentImages(second);
            assertTrue(placements(host).isEmpty());
        }
    }

    @Test void clipsSourceAndDestinationAndDoesNotReuploadOnTextRedraw() throws IOException {
        try (var host = terminal(); var child = terminal(); var view = new TerminalWidget(child)) {
            var wire = new StringBuilder();
            var overlay = new KittyOverlay(wire::append);
            byte[] pixels = new byte[64 * 32 * 4];
            pixels[4000] = 123;
            for (int i = 0; i < pixels.length; i += 3072) {
                int end = Math.min(i + 3072, pixels.length);
                child.write("\033_G" + (i == 0 ? "a=T,f=32,i=42,s=64,v=32,c=8,r=4," : "")
                        + "m=" + (end == pixels.length ? 0 : 1) + ";"
                        + Base64.getEncoder().encodeToString(java.util.Arrays.copyOfRange(pixels, i, end)) + "\033\\");
            }
            var clip = new Rect(2, 1, 4, 2);
            var buffer = Buffer.empty(clip);
            view.render(Rect.of(10, 8), buffer);
            view.presentImages(overlay);
            host.write(wire.toString());
            var p = placements(host).getFirst();
            assertEquals(2, p.viewportColumn());
            assertEquals(1, p.viewportRow());
            assertEquals(4, p.gridColumns());
            assertEquals(2, p.gridRows());
            assertEquals(16, p.sourceX());
            assertEquals(8, p.sourceY());
            assertEquals(32, p.sourceWidth());
            assertEquals(16, p.sourceHeight());
            assertArrayEquals(pixels, host.graphics().copyPixels(p.imageId()).orElseThrow());
            wire.setLength(0);
            child.write("text");
            view.render(Rect.of(10, 8), buffer);
            view.presentImages(overlay);
            assertTrue(wire.isEmpty());
        }
    }

    @Test void resolvesUnicodePlaceholdersWithoutLeakingChildIdsIntoText() throws IOException {
        try (var host = terminal(); var child = terminal(); var view = new TerminalWidget(child);
             var overlay = new KittyOverlay(host::write)) {
            child.write("\033_Ga=T,U=1,i=42,p=7,c=2,r=2,s=1,v=2,f=24;/wAAAAD/\033\\");
            String marker = Character.toString(0x10eeee);
            child.write("\033[38;2;0;0;42;58;2;0;0;7m\033[2;2H" + marker + "\u0305\u0305" + marker
                    + "\033[3;2H" + marker + "\u030d\u0305" + marker + "\033[0m");
            var buffer = Buffer.empty(Rect.of(40, 12));
            view.render(buffer.area(), buffer);
            assertFalse(buffer.toAnsiString().contains(marker));
            view.presentImages(overlay);
            var rows = placements(host);
            assertEquals(2, rows.size());
            assertEquals(rows.getFirst().imageId(), rows.getLast().imageId());
            assertEquals(List.of(0, 1), rows.stream().map(ImagePlacement::sourceY).sorted().toList());
        }
    }
}
