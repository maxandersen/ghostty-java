//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-vt:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dk.xam.ghostty.vt.CellStyle;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderState;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/**
 * Feeds an ANSI byte stream into a terminal in random-sized chunks (no PTY, no UI) and prints the
 * final screen, first as plain text, then re-rendered with bold/colors from the cell styles.
 *
 * <pre>
 *   AnsiStream                 # built-in sample (same as the raw-ffm example)
 *   AnsiStream file.log        # a recorded log, e.g. from `script -q out.log ls --color`
 *   cmd | AnsiStream -         # stdin
 * </pre>
 */
public class AnsiStream {
    /** Shared with examples.RawFfm so both layers can be compared. */
    static final String SAMPLE = "Hello, World!\r\n"
            + "\u001b[1;32mGreen Text\u001b[0m\r\n"
            + "\u001b[1;1HTop-left corner\r\n"
            + "\u001b[5B"
            + "Moved down!\r\n"
            + "\u001b[2K"
            + "New content \u001b[38;2;255;128;0mtruecolor\u001b[0m \u4e2d\u6587 e\u0301\r\n"
            + "Line A\r\nLine B\r\nLine C\r\n";

    public static void main(String[] args) throws IOException {
        byte[] input;
        if (args.length == 0) input = SAMPLE.getBytes(StandardCharsets.UTF_8);
        else if (args[0].equals("-")) input = System.in.readAllBytes();
        else input = Files.readAllBytes(Path.of(args[0]));

        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24);
             RenderState r = t.createRenderState()) {
            Random rnd = new Random(42);
            for (int pos = 0; pos < input.length; ) {           // arbitrary chunk boundaries
                int n = Math.min(input.length - pos, 1 + rnd.nextInt(7));
                t.write(input, pos, n);
                pos += n;
            }
            r.update();

            System.out.println("--- plain text (" + r.columns() + "x" + r.rows() + ") ---");
            int last = lastNonEmptyRow(r);
            for (int y = 0; y <= last; y++) System.out.println(r.row(y).text());

            System.out.println("--- styled ---");
            StringBuilder out = new StringBuilder();
            for (int y = 0; y <= last; y++) {
                r.row(y).forEachCell(c -> {
                    if (c.width() == CellWidth.SPACER_TAIL || c.width() == CellWidth.SPACER_HEAD) return;
                    int fg = c.foregroundRgb();
                    boolean bold = (c.styleFlags() & CellStyle.BOLD) != 0;
                    if (bold) out.append("\u001b[1m");
                    if (fg >= 0) out.append("\u001b[38;2;").append(fg >> 16).append(';')
                            .append((fg >> 8) & 0xff).append(';').append(fg & 0xff).append('m');
                    out.append(c.hasText() ? c.text() : " ");
                    if (bold || fg >= 0) out.append("\u001b[0m");
                });
                out.append('\n');
            }
            System.out.print(out);
            System.out.println("cursor: " + r.cursor());
        }
    }

    static int lastNonEmptyRow(RenderState r) {
        for (int y = r.rows() - 1; y >= 0; y--) if (!r.row(y).text().isEmpty()) return y;
        return -1;
    }
}
