package examples;

import dev.tamboui.layout.Rect;
import examples.TamboTerminal.Layout;
import examples.TamboTerminal.Split;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TamboTerminalTest {
    @Test void nestedSplitsTileOddSizesAndCollapseOnlyTheClosedBranch() {
        Rect[] bounds = new Rect[3];
        Layout left = r -> bounds[0] = r;
        Layout top = r -> bounds[1] = r;
        Layout bottom = r -> bounds[2] = r;
        Layout root = new Split(left, top, true);
        root = root.replace(top, new Split(top, bottom, false));
        root.place(new Rect(2, 1, 81, 25));
        assertArrayEquals(new Rect[]{new Rect(2, 1, 40, 25), new Rect(42, 1, 41, 12),
                new Rect(42, 13, 41, 13)}, bounds);

        root = root.replace(top, null);
        root.place(Rect.of(100, 30));
        assertEquals(Rect.of(50, 30), bounds[0]);
        assertEquals(new Rect(50, 0, 50, 30), bounds[2]);
        assertSame(left, root.replace(bottom, null));
        assertSame(bottom, root.replace(left, null));
    }
}
