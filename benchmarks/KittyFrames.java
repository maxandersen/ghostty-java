import dk.xam.ghostty.javafx.KittyPng;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import javafx.application.Platform;
import javafx.scene.image.PixelFormat;
import javafx.scene.text.Font;

/** Binary stdin/stdout bridge for kitty_suite.py. Only our emulator answers the PTY. */
public class KittyFrames {
    static void send(byte[] data) throws IOException {
        var out = new DataOutputStream(System.out);
        out.writeInt(data.length);
        out.write(data);
        out.flush();
    }

    static byte[] snapshot(Replay.Pane p) throws Exception {
        if (p.ours != null) p.ours.refresh();
        else p.redraw.invoke(p.upstream);
        p.snapshot();
        int w = 80 * p.cw, h = 24 * p.ch;
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = ((java.awt.image.DataBufferInt) image.getRaster().getDataBuffer()).getData();
        p.pixels.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), pixels, 0, w);
        var png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        return png.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        Replay.engine = "ours";
        KittyPng.install();
        Platform.startup(() -> Replay.font = Font.font(System.getenv().getOrDefault("FONT", "Menlo"), 16));
        try (var ours = Replay.fx(() -> new Replay.Pane("ours"));
             var mirror = Replay.fx(() -> new Replay.Pane("upstream"))) {
            var replies = new ByteArrayOutputStream();
            ours.vt.effects().onWritePty(replies::writeBytes);
            ours.vt.graphics().setStorageLimit(64L << 20);
            ours.vt.setDefaultColors(0xffffff, 0);
            Replay.fx(() -> {
                ours.resize(80, 24);
                mirror.resize(80, 24);
                if (ours.cw != mirror.cw || ours.ch != mirror.ch)
                    throw new IllegalStateException("Select a FONT with matching metrics");
                return null;
            });
            send(new byte[]{(byte)ours.cw, (byte)ours.ch});
            var input = new DataInputStream(new BufferedInputStream(System.in));
            for (int n; (n = input.readInt()) != -1;) {
                if (n == 0) {
                    send(Replay.fx(() -> snapshot(ours)));
                    send(Replay.fx(() -> snapshot(mirror)));
                } else {
                    if (n < 0 || n > 65536) throw new IOException("invalid batch size");
                    var batch = input.readNBytes(n);
                    if (batch.length != n) throw new EOFException();
                    ours.vt.write(batch);
                    Replay.fx(() -> mirror.write.invoke(mirror.session, batch));
                    send(replies.toByteArray());
                    replies.reset();
                }
            }
        } finally {
            Platform.exit();
        }
    }
}
