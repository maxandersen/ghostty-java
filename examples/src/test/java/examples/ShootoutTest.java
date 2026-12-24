package examples;

import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.ImagePlacement;
import dk.xam.ghostty.vt.TerminalMode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class ShootoutTest {
    @Test void sextantsIncludeTheFourGlyphsOutsideTheLegacyComputingBlock() {
        var mode = Shootout.Mode.SEXTANT;
        assertEquals(' ', Shootout.symbol(mode, 0));
        assertEquals('▌', Shootout.symbol(mode, 21));
        assertEquals('▐', Shootout.symbol(mode, 42));
        assertEquals(0x1fb3b, Shootout.symbol(mode, 62));
        assertEquals('█', Shootout.symbol(mode, 63));
    }

    @Test void gridDiffsStaticFramesAndResizesAcrossScenes() {
        var demo = new Shootout();
        assertTrue(demo.frame(22, 7).contains("Resize"));
        for (String name : Shootout.Scenes.NAMES) {
            var frame = demo.frame(81, 24);
            assertTrue(frame.contains(name));
            assertFalse(frame.contains("\033_G"));
            assertTrue(demo.frame(81, 24).contains("0B/f"));
            demo.update(KeyEvent.ofKey(KeyCode.RIGHT));
        }
        demo.update(MouseEvent.press(MouseButton.LEFT, 5, 4));
        demo.update(MouseEvent.release(MouseButton.LEFT, 5, 4));
        assertFalse(demo.frame(100, 30).contains("Braille"));
        demo.update(KeyEvent.ofChar('0'));
        assertTrue(demo.frame(42, 13).contains("Braille"));
    }

    @Test void comparisonKeysStepCenterAndSweepWithoutMovingWhenPaused() {
        var demo = new Shootout();
        demo.update(KeyEvent.ofChar('v'));
        demo.frame(80, 24);
        demo.update(KeyEvent.ofChar('h'));
        assertEquals(39, demo.divider(80));
        demo.update(KeyEvent.ofChar('L'));
        assertEquals(47, demo.divider(80));
        demo.update(KeyEvent.ofChar('H'));
        demo.update(KeyEvent.ofChar('l'));
        assertEquals(40, demo.divider(80));
        demo.update(KeyEvent.ofChar('a'));
        demo.advance(2);
        assertEquals(65, demo.divider(80));
        demo.update(KeyEvent.ofChar(' '));
        demo.advance(4);
        assertEquals(65, demo.divider(80));
        demo.update(KeyEvent.ofChar(' '));
        demo.advance(4);
        assertEquals(15, demo.divider(80));
        demo.update(KeyEvent.ofChar('='));
        demo.advance(2);
        assertEquals(40, demo.divider(80));
    }

    @Test void draggingComparisonCropsTheSameKittyImageAndReturningToTextDeletesIt() {
        var demo = new Shootout();
        demo.update(KeyEvent.ofChar('k'));
        demo.update(KeyEvent.ofChar('v'));
        try (var t = GhosttyTerminal.create(80, 24); var state = t.createRenderState()) {
            t.resize(80, 24, 8, 16);
            t.graphics().setStorageLimit(8 << 20);
            var placements = new ArrayList<ImagePlacement>();
            t.write(demo.frame(80, 24));
            state.update();
            state.forEachImage(placements::add);
            assertEquals(1, placements.size());
            var first = placements.getFirst();
            assertEquals(40, first.viewportColumn());
            var before = t.graphics().copyPixels(first.imageId()).orElseThrow();
            demo.update(MouseEvent.press(MouseButton.LEFT, 40, 4));
            demo.update(MouseEvent.drag(MouseButton.LEFT, 50, 4));
            demo.update(MouseEvent.release(MouseButton.LEFT, 50, 4));
            t.write(demo.frame(80, 24));
            state.update();
            placements.clear();
            state.forEachImage(placements::add);
            assertEquals(1, placements.size());
            assertEquals(50, placements.getFirst().viewportColumn());
            var after = t.graphics().copyPixels(first.imageId()).orElseThrow();
            int oldStride = 40 * 8 * 3, newStride = 30 * 8 * 3; // RGB bytes per scanline
            assertEquals(first.gridRows() * 16 * newStride, after.length);
            for (int row = 1; row <= first.gridRows() * 16; row++) {
                assertEquals(-1, java.util.Arrays.mismatch(before, row * oldStride - newStride, row * oldStride,
                        after, (row - 1) * newStride, row * newStride));
            }
            demo.update(KeyEvent.ofChar('k'));
            t.write(demo.frame(80, 24));
            assertTrue(t.graphics().image(first.imageId()).isEmpty());
            assertFalse(t.mode(TerminalMode.SYNCHRONIZED_OUTPUT));
        }
    }
}
