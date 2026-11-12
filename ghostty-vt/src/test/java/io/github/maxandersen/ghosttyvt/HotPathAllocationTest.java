package io.github.maxandersen.ghosttyvt;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Guards the spec requirement that per-frame rendering does not allocate proportionally to
 * rows x columns. Measured with per-thread allocation counters (HotSpot).
 */
class HotPathAllocationTest {

    @Test
    void fullGridTraversalWithPrimitiveAccessorsDoesNotAllocatePerCell() {
        int cols = 120, rows = 40;
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long tid = Thread.currentThread().threadId();
        try (GhosttyTerminal t = GhosttyTerminal.create(cols, rows); RenderState r = t.createRenderState()) {
            StringBuilder sb = new StringBuilder();
            for (int y = 0; y < rows; y++) sb.append("\u001b[3").append(y % 8).append("mrow ").append(y).append(" \u00e9\u4e2d\r\n");
            t.write(sb.toString());
            long[] sink = new long[1];
            Runnable frame = () -> {
                r.update();
                r.forEachRow(row -> row.forEachCell(c ->
                        sink[0] += c.codePoint() + c.foregroundRgb() + c.backgroundRgb() + c.styleFlags() + c.width().ordinal()));
                r.clean();
            };
            for (int i = 0; i < 300; i++) frame.run(); // JIT warm-up
            int frames = 200;
            long before = bean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < frames; i++) frame.run();
            long perFrame = (bean.getThreadAllocatedBytes(tid) - before) / frames;
            System.out.println("bytes/frame=" + perFrame + " bytes/cell=" + (double) perFrame / (cols * rows));
            assertTrue(perFrame < cols * rows, "hot path allocates per cell: " + perFrame + " bytes/frame");
        }
    }
}
