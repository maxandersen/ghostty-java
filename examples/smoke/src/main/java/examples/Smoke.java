package examples;

import io.github.maxandersen.ghosttyvt.GhosttyTerminal;
import io.github.maxandersen.ghosttyvt.RenderState;
import io.github.maxandersen.ghosttyvt.ffm.GhosttyLibrary;

/** Load check used by CI on every platform: exits 1 unless the native library works end to end. */
public class Smoke {
    public static void main(String[] args) {
        System.out.println(GhosttyLibrary.load());
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24);
             RenderState r = t.createRenderState()) {
            t.write("Hello \u001b[32mGhostty\u001b[0m!");
            r.update();
            String text = r.row(0).text();
            System.out.println(text);
            if (!text.equals("Hello Ghostty!")) {
                System.err.println("SMOKE FAILED: unexpected row text: " + text);
                System.exit(1);
            }
        }
        System.out.println("SMOKE OK");
    }
}
