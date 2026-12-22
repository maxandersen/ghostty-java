import dk.xam.ghostty.javafx.TerminalLinks;
import javafx.application.Platform;
import javafx.scene.text.Font;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.function.IntFunction;

/** Compare idle registration to actual hit testing, without a PTY or OS pointer. */
public class Links {
    static final String LINE = "https://example.org/a src/Foo.java:42:3 ".repeat(2)
            + "\033]8;;https://example.org/real\007label\033]8;;\007";
    static final byte[] FRAME = ("\033[H" + (LINE + "\033[K\r\n").repeat(39) + LINE).getBytes(StandardCharsets.UTF_8);

    public static void main(String[] args) throws Exception {
        Replay.engine = args[0];
        Platform.startup(() -> Replay.font = Font.font("Monospaced", 16));
        try {
            Replay.fx(() -> {
                Replay.run("links", Collections.nCopies(32, FRAME), 1, 3);
                if (Replay.engine.equals("links")) probe();
                return null;
            });
        } finally { Platform.exit(); }
    }

    static void enable(Replay.Pane pane) {
        var links = pane.ours.links();
        links.setOnHyperlink(_ -> { throw new AssertionError(); });
        links.addMatcher(TerminalLinks.URL, _ -> { throw new AssertionError(); });
        links.addMatcher(TerminalLinks.PATH, _ -> { throw new AssertionError(); });
    }

    static void probe() throws Exception {
        try (var pane = new Replay.Pane()) {
            pane.feed(FRAME);
            var links = pane.ours.links();
            measure("stationary", _ -> links.at(2, 0), true);
            measure("across", i -> links.at(i % 19, 0), true);
            measure("rows", i -> links.at(25, i % 40), true);
            measure("osc8", i -> links.at(81, i % 40), true);
            measure("underline", i -> links.hoverAt(i % 2 == 0 ? 2 : 25, 0), true);
            measure("viewport", _ -> {
                TerminalLinks.Hit last = null;
                for (int row = 0; row < 40; row++) for (int col = 0; col < 120; col++) {
                    var hit = links.at(col, row);
                    if (hit != null) last = hit;
                }
                return last;
            }, true);
            byte[] edit = "\033[1;100Hx".getBytes(StandardCharsets.UTF_8);
            measure("stream", _ -> {
                pane.vt.write(edit);
                pane.ours.refresh();
                return links.at(2, 0);
            }, true, pane);
            pane.feed(("\033[H" + "x".repeat(4800)).getBytes(StandardCharsets.UTF_8));
            measure("oversized", i -> links.at(10, i % 40), false);
        }
    }

    static void measure(String name, IntFunction<TerminalLinks.Hit> op, boolean expect) {
        measure(name, op, expect, null);
    }

    static void measure(String name, IntFunction<TerminalLinks.Hit> op, boolean expect, Replay.Pane drain) {
        int count = name.equals("viewport") ? 100 : 4000;
        long[] times = new long[count];
        long bytes = 0;
        for (int i = 0; i < count * 2; i++) {
            // Drain Canvas commands periodically outside the measurement, like a pulse.
            if (drain != null && i % 16 == 0) drain.snapshot();
            long before = Replay.threads.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            var hit = op.apply(i);
            times[i % count] = System.nanoTime() - start;
            if (i >= count) bytes += Replay.threads.getCurrentThreadAllocatedBytes() - before;
            if ((hit != null) != expect) throw new AssertionError(name);
        }
        Arrays.sort(times);
        System.out.printf("%s median=%dns p95=%dns alloc=%d B/op%n", name, times[count/2], times[count*95/100], bytes/count);
    }
}
