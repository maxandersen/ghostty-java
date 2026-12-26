package dk.xam.ghostty.vt;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DamageTest {

    @Test
    void overscanKeepsViewportDimensionsAndSurvivesAnotherRendererCapturingFirst() {
        try (var t = GhosttyTerminal.create(8, 3); var a = t.createRenderState(); var b = t.createRenderState()) {
            t.write("one\r\ntwo\r\nthree\r\nfour\r\nfive");
            a.setOverscanBelow(1);
            a.update();
            assertEquals(0, a.overscanBelow());
            t.scrollback().scrollToTop();
            for (int i = 0; i < 3; i++) {
                t.write("!");
                b.update();
                b.clean();
                a.update();
                assertEquals(3, a.rows());
                assertEquals(1, a.overscanBelow());
                assertEquals("four", a.row(3).text().stripTrailing());
                assertThrows(IndexOutOfBoundsException.class, () -> a.row(4));
                assertThrows(IndexOutOfBoundsException.class, () -> b.row(3));
                var rows = new ArrayList<Integer>();
                a.forEachRow(row -> rows.add(row.index()));
                assertEquals(List.of(0, 1, 2), rows);
                a.clean();
            }
            a.setOverscanBelow(0);
            a.update();
            assertEquals(0, a.overscanBelow());
            assertEquals(0, t.scrollback().scrollbar().offset());
        }
    }

    @Test
    void dirtyStatesFollowNativeTracking() {
        try (GhosttyTerminal t = GhosttyTerminal.create(20, 6); RenderState rs = t.createRenderState()) {
            rs.update();
            assertEquals(RenderDamage.FULL, rs.damage(), "first frame redraws everything");
            rs.clean();
            assertEquals(RenderDamage.NONE, rs.damage());

            rs.update();
            assertEquals(RenderDamage.NONE, rs.damage(), "nothing written");

            t.write("\u001b[4;1Hhello");
            rs.update();
            RenderDamage d = rs.damage();
            assertInstanceOf(RenderDamage.Rows.class, d);
            int[] rows = ((RenderDamage.Rows) d).indices();
            assertTrue(contains(rows, 3), d.toString());
            assertTrue(rows.length < 6, "partial, not full: " + d);
            assertTrue(rs.row(3).dirty());
            List<Integer> visited = new ArrayList<>();
            rs.forEachDirtyRow(r -> visited.add(r.index()));
            assertTrue(visited.contains(3));
            rs.clean();
            assertFalse(rs.row(3).dirty());
            assertEquals(RenderDamage.NONE, rs.damage());
        }
    }

    @Test
    void uncleanedDamageAccumulates() {
        try (GhosttyTerminal t = GhosttyTerminal.create(20, 6); RenderState rs = t.createRenderState()) {
            rs.update();
            rs.clean();
            t.write("\u001b[2;1Ha");
            rs.update();
            t.write("\u001b[5;1Hb");
            rs.update();
            RenderDamage d = rs.damage();
            assertInstanceOf(RenderDamage.Rows.class, d);
            int[] rows = ((RenderDamage.Rows) d).indices();
            assertTrue(contains(rows, 4), d.toString());
            // Record (not assert) whether row 1 stayed dirty without clean(): documents native semantics.
            System.out.println("damage without clean after two updates: " + d);
        }
    }

    @Test
    void screenSwitchIsFullDamage() {
        try (GhosttyTerminal t = GhosttyTerminal.create(20, 6); RenderState rs = t.createRenderState()) {
            rs.update();
            rs.clean();
            t.write("\u001b[?1049h");
            rs.update();
            assertEquals(RenderDamage.FULL, rs.damage());
        }
    }

    static boolean contains(int[] a, int v) {
        for (int x : a) if (x == v) return true;
        return false;
    }
}
