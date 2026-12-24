package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.ImagePlacement;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class KittyPlacementsTest {
    @Test void overlaySkipsBelowTextAndOrdersByZ() {
        try (var terminal = GhosttyTerminal.create(8, 4); var state = terminal.createRenderState()) {
            terminal.resize(8, 4, 8, 16);
            terminal.graphics().setStorageLimit(1024 * 1024);
            String put = "\033_Ga=T,C=1,q=2,c=1,r=1,s=1,v=1,f=24,";
            terminal.write(put + "i=1,z=2;/wAA\033\\" + put + "i=2,z=-1;/wAA\033\\" + put + "i=3,z=0;/wAA\033\\");
            state.update();
            assertEquals(List.of(3, 1), KittyPlacements.overlay(state).stream().map(ImagePlacement::imageId).toList());
        }
    }
}
