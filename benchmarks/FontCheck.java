import javafx.application.Platform;
import javafx.scene.SnapshotParameters;
import javafx.scene.text.Font;
import javafx.scene.transform.Scale;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Feed identical prompt and font samples through both renderers, outside timed replay. */
public class FontCheck {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("--fonts OUTPUT_DIR FAMILY SIZE < sample.txt");
        var dir = Files.createDirectories(Path.of(args[0]));
        var sample = new String(System.in.readAllBytes(), UTF_8).replace("\r\n", "\n");
        var bytes = (sample + "\n"
                + "\033[48;2;192;72;30m ~/src \033[38;2;192;72;30;48;2;21;93;142m\uE0B0"
                + "\033[37m \uE0A0 main \033[0;38;2;21;93;142m\uE0B0\033[0m λ ❯\n"
                + "e\u0301|界|你好|👩‍💻|👨‍👩‍👧‍👦|🇩🇰|👍🏾|X\n"
                + "\033[?2027he\u0301|界|你好|👩‍💻|👨‍👩‍👧‍👦|🇩🇰|👍🏾|X\n"
                + "X界e\u0301👩‍💻Z").replace("\n", "\r\n").getBytes(UTF_8);
        var task = new FutureTask<Void>(() -> {
            Replay.font = Font.font(args[1], Double.parseDouble(args[2]));
            System.out.println(Replay.font);
            for (var engine : new String[]{"ours", "upstream"}) {
                try (var pane = new Replay.Pane(engine)) {
                    if (pane.ours != null) {
                        var emoji = dk.xam.ghostty.javafx.EmojiRenderer.create();
                        System.out.println("Color emoji probe: " + emoji.isSupported());
                        if (emoji.isSupported()) pane.ours.setEmojiRenderer(emoji);
                    }
                    pane.feed(bytes);
                    System.out.printf("%s: %dx%d cells%n", engine, pane.cw, pane.ch);
                    for (int scale : new int[]{1, 2}) {
                        var params = new SnapshotParameters();
                        params.setTransform(new Scale(scale, scale));
                        var image = pane.node().snapshot(params, null);
                        var out = new BufferedImage((int) image.getWidth(), (int) image.getHeight(), BufferedImage.TYPE_INT_RGB);
                        for (int y = 0; y < out.getHeight(); y++)
                            for (int x = 0; x < out.getWidth(); x++)
                                out.setRGB(x, y, image.getPixelReader().getArgb(x, y));
                        ImageIO.write(out, "png", dir.resolve(engine + "-" + scale + "x.png").toFile());
                    }
                }
            }
            return null;
        });
        Platform.startup(task);
        try { task.get(); } finally { Platform.exit(); }
    }
}
