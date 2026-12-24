//JAVA 25+
//DEPS dev.tamboui:tamboui-toolkit:0.7.0
//DEPS dev.tamboui:tamboui-jline3-backend:0.7.0
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dev.tamboui.buffer.Buffer;
import dev.tamboui.buffer.Cell;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Style;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Line;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.Event;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.ResizeEvent;
import dev.tamboui.tui.event.TickEvent;

import java.time.Duration;
import java.util.Base64;

/** A self-contained terminal test card. Run with jbang Playground.java. */
public class Playground {
    private static final String[] TABS = {"1 Waves", "2 Color", "3 Kitty"};
    private static final Color INK = Color.hex("#10152b");
    private static final Style BASE = Style.create().bg(INK).fg(Color.hex("#eef2ff"));
    private static final Style MINT = BASE.fg(Color.hex("#63f7ce"));
    private static final Style SOFT = BASE.fg(Color.hex("#a6b0d7"));
    private static final int IMAGE_ID = java.util.concurrent.ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
    private static final String DELETE_IMAGE = "\033_Ga=d,d=I,i=" + IMAGE_ID + ",q=2\033\\";
    private static final String CLEAR_PROGRESS = "\033]9;4;0;0\033\\";
    private int page, tick;
    private boolean paused, progress;
    private String input = "Type or click";
    private Rect tabs = Rect.ZERO;
    private Rect plot = Rect.ZERO;

    public static void main(String[] args) throws Exception {
        var config = TuiConfig.builder().mouseCapture(true).tickRate(Duration.ofMillis(70)).build();
        try (var tui = TuiRunner.create(config)) {
            new Playground().run(tui);
        }
    }

    private void run(TuiRunner tui) throws Exception {
        var out = tui.backend();
        boolean image = false, firstFrame = true;
        int sent = -1;
        try {
            while (tui.isRunning() && !Thread.currentThread().isInterrupted()) {
                if (!firstFrame) {
                    var event = tui.pollEvent(Duration.ofMillis(250));
                    if (event instanceof KeyEvent key && key.isPress()
                            && (key.isCharIgnoreCase('q') || key.isCtrlC() || key.code() == KeyCode.ESCAPE)) return;
                    if (!update(event)) continue;
                    if (image && (page != 2 || event instanceof ResizeEvent)) {
                        out.writeRaw(DELETE_IMAGE);
                        image = false;
                    }
                }
                firstFrame = false;
                // TamboUI wraps each changed frame in synchronized output (DEC 2026).
                tui.draw(this::draw);
                if (page == 2 && !plot.isEmpty() && !image) {
                    image = true;
                    out.writeRaw(kitty(plot));
                }
                int percent = progress ? tick % 101 : -1;
                if (percent != sent) {
                    sent = percent;
                    out.writeRaw(progress ? "\033]9;4;1;" + percent + "\033\\" : CLEAR_PROGRESS);
                }
                out.flush();
            }
        } finally {
            if (image) out.writeRaw(DELETE_IMAGE);
            if (sent >= 0) out.writeRaw(CLEAR_PROGRESS);
            out.flush();
        }
    }

    boolean update(Event event) {
        if (event instanceof TickEvent) {
            if (paused || (page != 0 && !progress)) return false;
            tick = (tick + 1) % 10100;
        } else if (event instanceof KeyEvent key && key.isPress()) {
            input = "Key  " + (key.codePoint() > 0 ? "U+%04X".formatted(key.codePoint()) : key.code());
            if (key.isLeft()) page = (page + 2) % 3;
            else if (key.isRight() || key.code() == KeyCode.TAB) page = (page + 1) % 3;
            else if (key.isChar(' ')) paused = !paused;
            else if (key.isCharIgnoreCase('p')) progress = !progress;
            else if (key.isChar('1')) page = 0;
            else if (key.isChar('2')) page = 1;
            else if (key.isChar('3')) page = 2;
        } else if (event instanceof MouseEvent mouse) {
            input = mouse.kind() + "  " + mouse.x() + "," + mouse.y();
            if (mouse.isScroll()) {
                page = (page + switch (mouse.kind()) {
                    case SCROLL_UP, SCROLL_LEFT -> 2;
                    default -> 1;
                }) % 3;
            } else if (mouse.isPress() && mouse.isLeftButton()) {
                if (tabs.contains(mouse.x(), mouse.y())) page = (mouse.x() - tabs.x()) * 3 / tabs.width();
                else if (plot.contains(mouse.x(), mouse.y())) paused = !paused;
            } else return false;
        } else return event instanceof ResizeEvent;
        return true;
    }

    void draw(Frame frame) {
        Buffer b = frame.buffer();
        int w = b.width(), h = b.height();
        int x = b.area().x(), y = b.area().y();
        if (w < 27 || h < 8) {
            tabs = plot = Rect.ZERO;
            b.setString(0, 0, "Resize to 27×8 · q quit", MINT);
            return;
        }
        b.fill(b.area(), new Cell(" ", BASE));
        b.setString(x + 1, y, "◆ Playground", MINT.bold());
        if (w >= 52) b.setLine(x + 17, y, Line.styled(input, SOFT), w - 30);
        String status = (paused ? "Ⅱ " : "") + (progress ? tick % 101 + "%" : "TamboUI");
        b.setString(x + w - status.length() - 1, y, status, SOFT);
        for (int i = 0; i < w; i++) b.setString(x + i, y + 1, "━", tint(i, w));
        tabs = new Rect(x, y + 2, w, 1);
        for (int i = 0; i < 3; i++) {
            int left = (i * w + 2) / 3, width = ((i + 1) * w + 2) / 3 - left;
            Style style = page == i ? MINT.reversed().bold() : SOFT;
            b.fill(new Rect(x + left, tabs.y(), width, 1), new Cell(" ", style));
            b.setString(x + left + (width - TABS[i].length()) / 2, tabs.y(), TABS[i], style);
        }
        int footer = y + h - 1;
        if (h >= 11) {
            int col = b.setString(x + 1, footer - 2, "Bold ", BASE.bold());
            col = b.setString(col, footer - 2, "Italic ", MINT.italic());
            col = b.setString(col, footer - 2, "Strike", SOFT.crossedOut());
            if (w >= 57) b.setString(col, footer - 2, "  ✦  λ  漢字  ☕  🚀", BASE);
            if (w >= 70) b.setString(x + 42, footer - 2, "Nerd  \uf07b  \ue674", MINT);
            if (w < 35) b.setString(col, footer - 2, "  ✦ λ", BASE);
            if (w >= 35) b.setString(x + w - 15, footer - 2, "tamboui.dev ↗",
                    MINT.underlined().hyperlink("https://tamboui.dev"));
        }
        plot = new Rect(x, y + 3, w, h - (h >= 11 ? 6 : 5));
        if (page == 0) waves(b);
        if (page == 1) palette(b);
        if (page == 2) b.setString(x + 1, plot.bottom() - 1, w >= 45
                ? "Kitty RGB · blank if unsupported" : "Kitty RGB · optional", SOFT);
        b.setString(x + 1, footer - 1, w >= 50 ? "← → / click tabs / wheel   Space pause   p meter" : "← → tabs  Space pause", SOFT);
        b.setString(x + 1, footer, w >= 50 ? "DEC 2026 sync  ·  OSC 9;4 progress" : "p meter", MINT);
        b.setString(x + w - 7, footer, "q quit", BASE.bold());
    }

    private static Style tint(int col, int width) {
        float hue = 0.46f + 0.52f * col / (width - 1);
        int rgb = java.awt.Color.HSBtoRGB(hue, .6f, 1);
        return BASE.fg(Color.rgb(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255));
    }

    private static final int[] DOTS = {1, 2, 4, 64, 8, 16, 32, 128};

    private void waves(Buffer b) {
        int[] dots = new int[plot.height()];
        for (int x = 0; x < plot.width(); x++) {
            java.util.Arrays.fill(dots, 0);
            for (int side = 0; side < 2; side++) {
                double u = (2 * x + side) * Math.PI / plot.width();
                for (int i = 0; i < 5; i++) {
                    double wave = Math.sin(2 * u + tick * Math.PI / 50 + i * .38) * Math.sin(u + i * .12);
                    int y = (int) ((.5 + .45 * wave) * plot.height() * 4);
                    dots[y / 4] |= DOTS[side * 4 + y % 4];
                }
            }
            Style style = tint(x, plot.width());
            for (int y = 0; y < dots.length; y++) {
                if (dots[y] != 0) b.setString(plot.x() + x, plot.y() + y, Character.toString(0x2800 + dots[y]), style);
            }
        }
    }

    private void palette(Buffer b) {
        // Scale the 16 palette bands independently across the two halves of each cell.
        int halves = plot.height() * 2;
        for (int row = 0; row < plot.height(); row++) {
            int upper = 2 * row * 16 / halves;
            int lower = (2 * row + 1) * 16 / halves;
            for (int col = 0; col < 16; col++) {
                int left = col * plot.width() / 16, right = (col + 1) * plot.width() / 16;
                Style pair = BASE.fg(Color.indexed(upper * 16 + col)).bg(Color.indexed(lower * 16 + col));
                b.setString(plot.x() + left, plot.y() + row, "▀".repeat(right - left), pair);
            }
        }
    }

    // A single Kitty packet (under 4096 base64 characters), no file or capability probe.
    static String kitty(Rect area) {
        byte[] rgb = new byte[32 * 24 * 3];
        int n = 0;
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 32; x++) {
                boolean sun = (x - 20) * (x - 20) + (y - 10) * (y - 10) < 36;
                int color = y >= 13 + Math.abs(x - 9) / 2 || y >= 16 + Math.abs(x - 27) / 2
                        ? 0x201c50 : sun ? 0xffef99 : 0x623cb0 + y * 0x070200;
                rgb[n++] = (byte) (color >> 16);
                rgb[n++] = (byte) (color >> 8);
                rgb[n++] = (byte) color;
            }
        }
        // Fit the 4:3 image above the caption, assuming cells twice as tall as wide.
        int rows = Math.min(area.height() - 1, Math.round(area.width() * 3f / 8));
        int cols = Math.min(area.width(), Math.round(rows * 8f / 3));
        int top = area.y() + (area.height() - 1 - rows) / 2;
        int left = area.x() + (area.width() - cols) / 2;
        return "\0337\033[" + (top + 1) + ";" + (left + 1)
                + "H\033_Ga=T,f=24,s=32,v=24,i=" + IMAGE_ID + ",q=2,C=1,c=" + cols + ",r=" + rows + ";"
                + Base64.getEncoder().encodeToString(rgb) + "\033\\\0338";
    }
}
