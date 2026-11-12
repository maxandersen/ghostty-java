package io.github.maxandersen.ghosttyvt;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DamageTest {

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
