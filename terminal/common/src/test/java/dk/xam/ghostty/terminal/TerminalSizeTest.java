package dk.xam.ghostty.terminal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalSizeTest {
    @Test void scalesEachCellBeforeComputingGridPixels() {
        var size = TerminalSize.scaled(80, 24, 9, 17, 1.25, 1.5);
        assertEquals(new TerminalSize(80, 24, 11, 26), size);
        assertEquals(880, size.widthPx());
        assertEquals(624, size.heightPx());
        assertThrows(IllegalArgumentException.class, () -> new TerminalSize(0, 24, 9, 17));
        assertThrows(IllegalArgumentException.class, () -> new TerminalSize(80, 24, 9, 0));
        assertThrows(IllegalArgumentException.class, () -> new TerminalSize(80, 24, Integer.MAX_VALUE, 17));
    }
}
