//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-javafx:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED,javafx.graphics

package examples;

import dk.xam.ghostty.javafx.TerminalView;
import dk.xam.ghostty.vt.GhosttyTerminal;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import javax.imageio.ImageIO;
import javafx.scene.image.PixelFormat;
import java.nio.file.Path;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

public final class Playback {
    // A non-Application main also works on the class path.
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("--png")) {
            System.setProperty("glass.platform", "Headless");
            System.setProperty("prism.order", "sw");
        }
        Application.launch(Demo.class, args);
    }

    public static final class Demo extends Application {
        private GhosttyTerminal terminal;
        private TerminalView view;

        @Override public void start(Stage stage) throws Exception {
            terminal = GhosttyTerminal.create(80, 24);
            terminal.setDefaultColors(0xdce5f4, 0x131a26);
            view = new TerminalView(terminal);
            view.setAutoResize(false); // Preserve the recording’s grid.
            var args = getParameters().getRaw();
            boolean png = !args.isEmpty() && args.getFirst().equals("--png");
            var input = png ? args.subList(1, args.size()) : args;
            if (input.isEmpty()) {
                terminal.write("\r\n  \033[1mGhostty for Java\033[0m   /   JavaFX Canvas\r\n\r\n");
                for (int i = 0; i < 16; i++) terminal.write("\033[48;5;" + i + "m     ");
                terminal.write("\033[0m\r\n\r\n  \033[38;2;89;222;171m✓\033[0m  UTF-8   世界   e\u0301   ─┬─\r\n"
                        + "  \033[1mBold\033[0m   \033[3mItalic\033[0m   \033[4mUnderline\033[0m   \033[7mInverse\033[0m\r\n\r\n  $ ");
            } else {
                terminal.write(Files.readAllBytes(Path.of(input.getFirst())));
            }
            view.finishOutput();
            if (png) {
                try {
                    var image = view.snapshot(null, null);
                    int w = (int) image.getWidth(), h = (int) image.getHeight();
                    int[] pixels = new int[w * h];
                    image.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), pixels, 0, w);
                    var output = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                    output.setRGB(0, 0, w, h, pixels, 0, w);
                    Path dir = Files.createDirectories(Path.of("target"));
                    ImageIO.write(output, "png", dir.resolve("terminal.png").toFile());
                } finally {
                    javafx.application.Platform.exit();
                }
                return;
            }
            stage.setTitle("Ghostty JavaFX — output only");
            stage.setResizable(false);
            stage.setScene(new Scene(view));
            stage.show();
        }

        @Override public void stop() {
            if (view != null) view.close();
            if (terminal != null) terminal.close();
        }
    }
}
