//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-vt:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.ffm.GhosttyLibrary;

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
