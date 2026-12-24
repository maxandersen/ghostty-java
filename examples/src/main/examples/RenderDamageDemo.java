//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-vt:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderDamage;
import dk.xam.ghostty.vt.RenderState;

import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;

/**
 * Pull-based rendering loop: write, update, draw only damaged rows, clean. Then a small
 * measurement of write throughput and per-frame allocation on the hot path (primitive
 * CellView accessors only). Numbers are an observation for this machine, not an SLA.
 */
public class RenderDamageDemo {

    public static void main(String[] args) {
        int cols = 120, rows = 40;
        try (GhosttyTerminal t = GhosttyTerminal.create(cols, rows);
             RenderState r = t.createRenderState()) {

            System.out.println("--- damage per frame ---");
            frame(t, r, "");                                   // first frame: FULL
            frame(t, r, "");                                   // nothing changed: NONE
            frame(t, r, "\u001b[5;1Hstatus: \u001b[32mok\u001b[0m"); // one row
            frame(t, r, "\u001b[10;1Hx\u001b[20;1Hy");          // two rows
            frame(t, r, "\u001b[?1049h");                      // alt screen: FULL
            frame(t, r, "\u001b[?1049l");

            // ---------------------------------------------------------------- measurement
            byte[] log = representativeLog(20_000);
            var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            long tid = Thread.currentThread().threadId();

            for (int i = 0; i < 3; i++) t.write(log); // warm-up
            long t0 = System.nanoTime();
            int reps = 10;
            for (int i = 0; i < reps; i++) t.write(log);
            double secs = (System.nanoTime() - t0) / 1e9;
            System.out.printf("%n--- write throughput ---%n%.1f MiB in %.3fs = %.1f MiB/s%n",
                    reps * log.length / 1048576.0, secs, reps * log.length / 1048576.0 / secs);

            long[] sink = new long[1];
            Runnable fullFrame = () -> {
                r.update();
                r.forEachRow(row -> row.forEachCell(c -> sink[0] += c.codePoint() + c.foregroundRgb() + c.backgroundRgb() + c.styleFlags()));
                r.clean();
            };
            for (int i = 0; i < 200; i++) { t.write("\u001b[1;1Hframe " + i); fullFrame.run(); } // warm-up/JIT
            int frames = 500;
            long a0 = bean.getThreadAllocatedBytes(tid);
            long f0 = System.nanoTime();
            for (int i = 0; i < frames; i++) {
                t.write("\u001b[1;1Hframe " + i);
                fullFrame.run();
            }
            long f1 = System.nanoTime();
            long a1 = bean.getThreadAllocatedBytes(tid);
            double perFrameUs = (f1 - f0) / 1e3 / frames;
            double perFrameBytes = (a1 - a0) / (double) frames;
            System.out.printf("%n--- full-grid traversal (%dx%d = %d cells, 4 primitive reads/cell) ---%n", cols, rows, cols * rows);
            System.out.printf("%.1f us/frame, %.0f bytes allocated/frame (%.2f bytes/cell)%n",
                    perFrameUs, perFrameBytes, perFrameBytes / (cols * rows));

            // Dirty-only frames: the realistic case for a renderer.
            a0 = bean.getThreadAllocatedBytes(tid);
            f0 = System.nanoTime();
            for (int i = 0; i < frames; i++) {
                t.write("\u001b[1;1Hframe " + i);
                r.update();
                r.forEachDirtyRow(row -> row.forEachCell(c -> sink[0] += c.codePoint()));
                r.clean();
            }
            f1 = System.nanoTime();
            a1 = bean.getThreadAllocatedBytes(tid);
            System.out.printf("dirty-rows-only: %.1f us/frame, %.0f bytes allocated/frame%n",
                    (f1 - f0) / 1e3 / frames, (a1 - a0) / (double) frames);
            System.out.printf("env: %s %s, %s %s, %d cpus (checksum %d)%n",
                    System.getProperty("os.name"), System.getProperty("os.arch"),
                    System.getProperty("java.vm.name"), System.getProperty("java.version"),
                    Runtime.getRuntime().availableProcessors(), sink[0] & 0xff);
        }
    }

    static void frame(GhosttyTerminal t, RenderState r, String bytes) {
        t.write(bytes);
        r.update();
        RenderDamage d = r.damage();
        int[] drawn = {0};
        r.forEachDirtyRow(row -> drawn[0]++);
        System.out.printf("%-12s rows drawn=%d%n", d, drawn[0]);
        r.clean();
    }

    /** Colored, cursor-moving output similar to a build log / ls --color. */
    static byte[] representativeLog(int lines) {
        StringBuilder sb = new StringBuilder();
        String[] colors = {"31", "32", "33", "34", "1;35", "38;5;208", "38;2;120;200;80"};
        for (int i = 0; i < lines; i++) {
            sb.append("\u001b[").append(colors[i % colors.length]).append('m')
              .append(String.format("[%05d]", i)).append("\u001b[0m ")
              .append("compiling src/main/java/pkg/Module").append(i % 97).append(".java ")
              .append(i % 10 == 0 ? "\u001b[2K\r" : "")
              .append("\u2713 done \u00e9\r\n");
            if (i % 50 == 0) sb.append("\u001b[A\u001b[K");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
