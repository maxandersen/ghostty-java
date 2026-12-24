//JAVA 25+
//DEPS dev.tamboui:tamboui-tui:0.7.0
//DEPS dev.tamboui:tamboui-jline3-backend:0.7.0
//DEPS org.slf4j:slf4j-nop:2.0.13
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dev.tamboui.layout.Rect;
import dev.tamboui.tui.TuiConfig;
import dev.tamboui.tui.TuiRunner;
import dev.tamboui.tui.event.*;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import javax.imageio.ImageIO;

import static java.lang.Math.*;

/** One scene, six encoders. TamboUI owns input and terminal lifecycle; we count our own output. */
public class Shootout {
    enum Mode {
        ASCII("ASCII", 1, 1), HALF("Half blocks", 1, 2), QUAD("Quadrants", 2, 2),
        SEXTANT("Sextants", 2, 3), BRAILLE("Braille", 2, 4), BLOCK("Solid RGB", 1, 1), KITTY("Kitty RGB", 8, 16);
        final String label;
        final int dx, dy;
        Mode(String label, int dx, int dy) { this.label = label; this.dx = dx; this.dy = dy; }
    }

    private static final String CSI = "\033[";
    private static final String BAR = "\033[0;1;38;2;115;243;212;48;2;26;39;63m";
    private static final String INFO = "\033[0;38;2;172;195;225;48;2;16;24;42m";
    private static final int INK = 0x090e1b;
    private final int imageId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
    private final Mode[] modes = {Mode.ASCII, Mode.HALF, Mode.QUAD, Mode.SEXTANT, Mode.BRAILLE, Mode.BLOCK};
    private final Panel[] panels = new Panel[6];
    private int scene, zoom = -1, left = 4, right = 5;
    private boolean split, autoSlide, paused, mono, dither, stats = true, imageVisible;
    private double time, pitch, yaw, speed = 1, slidePhase;
    private int grabX = -1, grabY, fps, lastWidth, lastHeight;
    private boolean dragged;
    private BufferedImage photo, source;

    public static void main(String[] args) throws Exception {
        var demo = new Shootout();
        for (String arg : args) {
            if (arg.equals("--kitty")) demo.modes[5] = Mode.KITTY;
            else if (demo.photo == null) {
                demo.photo = readImage(Path.of(arg));
                demo.scene = Scenes.NAMES.length;
            } else throw new IllegalArgumentException("Usage: Shootout.java [--kitty] [image.png]");
        }
        var config = TuiConfig.builder().mouseCapture(true).noTick().build();
        try (var tui = TuiRunner.create(config)) {
            demo.run(tui);
        }
    }

    private static BufferedImage readImage(Path path) throws IOException {
        try (var input = ImageIO.createImageInputStream(path.toFile())) {
            if (input == null) throw new IOException("Cannot open " + path);
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Unsupported image: " + path);
            var reader = readers.next();
            try {
                reader.setInput(input);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 16 * 1024 * 1024)
                    throw new IOException("Image exceeds 16 megapixels");
                return reader.read(0);
            } finally { reader.dispose(); }
        }
    }

    private void run(TuiRunner tui) throws IOException {
        var out = tui.backend();
        long last = System.nanoTime(), start = last, due = last;
        int frames = 0;
        boolean dirty = true;
        try {
            out.writeRaw(CSI + "?25l" + CSI + "2J");
            while (tui.isRunning() && !Thread.currentThread().isInterrupted()) {
                long now = System.nanoTime();
                boolean animate = !paused && (autoSlide || scene < Scenes.NAMES.length);
                if (dirty || (animate && now >= due)) {
                    advance(min(.25, (now - last) * 1e-9));
                    if (!animate || now - last > 1_000_000_000L) {
                        fps = frames = 0;
                        start = now;
                    } else if (now - start >= 500_000_000L) {
                        fps = (int) round(frames * 1e9 / (now - start));
                        start = now;
                        frames = 0;
                    }
                    last = now;
                    due = now + 83_333_333L;
                    var size = out.size();
                    out.writeRaw(frame(size.width(), size.height()));
                    out.flush();
                    ++frames;
                    dirty = false;
                }
                var event = tui.pollEvent(Duration.ofMillis(animate ? max(0, due - System.nanoTime()) / 1_000_000 + 1 : 200));
                if (event instanceof KeyEvent key && key.isPress()
                        && (key.isCharIgnoreCase('q') || key.isCtrlC() || key.code() == KeyCode.ESCAPE)) break;
                dirty = update(event);
            }
        } finally {
            out.writeRaw((imageVisible ? deleteImage() : "") + CSI + "0m" + CSI + "?2026l" + CSI + "?25h");
            out.flush();
        }
    }

    void advance(double seconds) {
        if (paused) return;
        time += seconds * speed;
        if (autoSlide) slidePhase += seconds * PI / 4; // Eight seconds per round trip.
    }

    // Leave room for both panel titles, even at the ends of the sweep.
    int divider(int width) {
        return (int) round(width * .5 + (width * .5 - 15) * sin(slidePhase));
    }

    private void moveDivider(int x) {
        autoSlide = false;
        if (lastWidth > 30) slidePhase = asin(clamp((2.0 * x - lastWidth) / (lastWidth - 30), -1, 1));
    }

    boolean update(Event event) {
        if (event instanceof KeyEvent key && split && key.isPressOrRepeat()
                && (key.isCharIgnoreCase('h') || key.isCharIgnoreCase('l'))) {
            boolean big = key.hasShift() || Character.isUpperCase(key.codePoint());
            int step = big ? round(lastWidth / 10f) : 1;
            moveDivider(divider(lastWidth) + (key.isCharIgnoreCase('h') ? -step : step));
            return true;
        }
        if (event instanceof KeyEvent key && key.isPress()) {
            int c = Character.toLowerCase(key.codePoint());
            if (key.isLeft() || key.isRight()) nextScene(key.isLeft() ? -1 : 1);
            else if (c >= '0' && c <= '6') { zoom = c - '1'; split = autoSlide = false; }
            else if (c == 'v') {
                if (!split && zoom >= 0) { left = zoom; if (right == left) right = (left + 1) % 6; }
                split = !split;
                autoSlide = false;
                zoom = -1;
            } else if (split && c == 'a') {
                autoSlide = !autoSlide;
            } else if (split && c == '=') {
                autoSlide = false;
                slidePhase = 0;
            } else if (split && (c == '[' || c == ']')) {
                if (c == '[') left = nextMode(left, right);
                else right = nextMode(right, left);
            } else if (c == ' ') paused = !paused;
            else if (c == 'i') stats = !stats;
            else if (c == 'c') mono = !mono;
            else if (c == 'd') dither = !dither;
            else if (c == 'k') modes[5] = modes[5] == Mode.KITTY ? Mode.BLOCK : Mode.KITTY;
            else if (c == '+' || c == '=') speed = min(4, speed * 2);
            else if (c == '-') speed = max(.25, speed / 2);
            else return false;
        } else if (event instanceof MouseEvent mouse) {
            int x = mouse.x(), y = mouse.y();
            if (mouse.isScroll()) nextScene(mouse.kind() == MouseEventKind.SCROLL_UP ? -1 : 1);
            else if (mouse.isPress() && mouse.isLeftButton()) {
                grabX = x;
                grabY = y;
                dragged = false;
                return false;
            } else if (grabX >= 0 && mouse.kind() == MouseEventKind.DRAG) {
                if (split) moveDivider(x);
                else { yaw += (x - grabX) * .06; pitch += (y - grabY) * .12; }
                grabX = x;
                grabY = y;
                dragged = true;
            } else if (mouse.isRelease() && grabX >= 0) {
                grabX = -1;
                if (dragged || split) return false;
                for (int i = 0; i < panels.length; i++) {
                    if (panels[i] != null && panels[i].area.contains(x, y)) {
                        zoom = zoom == i ? -1 : i;
                        return true;
                    }
                }
                return false;
            } else return false;
        } else return event instanceof ResizeEvent;
        return true;
    }

    private int nextMode(int current, int other) {
        int next = (current + 1) % modes.length;
        return next == other ? (next + 1) % modes.length : next;
    }

    private void nextScene(int delta) {
        scene = floorMod(scene + delta, Scenes.NAMES.length + (photo == null ? 0 : 1));
        time = pitch = yaw = 0;
    }

    private static void at(StringBuilder out, int x, int y) {
        out.append(CSI).append(y + 1).append(';').append(x + 1).append('H');
    }

    private static void line(StringBuilder out, int x, int y, int width, String color, String text) {
        at(out, x, y);
        out.append(color).append(text, 0, min(width, text.length())).append(" ".repeat(max(0, width - text.length())));
    }

    String frame(int w, int h) {
        var out = new StringBuilder(CSI + "?2026h");
        if (imageVisible) out.append(deleteImage());
        imageVisible = false;
        if (w < 42 || h < 13) {
            Arrays.fill(panels, null);
            out.append(CSI).append("2J");
            line(out, 0, 0, w, BAR, " Resize to 42x13 / q quit");
        } else {
            int cols = split ? 2 : zoom >= 0 ? 1 : w >= 72 ? 3 : 2;
            int rows = split || zoom >= 0 ? 1 : 6 / cols;
            int notes = !stats ? 0 : (h - 3) / rows >= 7 ? 2 : 1;
            int width = w / cols, height = (h - 3) / rows - 1 - notes;
            int full = split ? w : width;
            drawSource(full, height);
            int cut = divider(w);
            boolean reset = w != lastWidth || h != lastHeight;
            lastWidth = w;
            lastHeight = h;
            for (int i = 0; i < panels.length; i++) {
                if (split ? i != left && i != right : zoom >= 0 && i != zoom) {
                    panels[i] = null;
                    continue;
                }
                int x = split ? (i == left ? 0 : cut) : i % cols * width;
                int y = 2 + (zoom >= 0 || split ? 0 : i / cols * (height + 1 + notes));
                var area = new Rect(x, y, split ? (i == left ? cut : w - cut) : width, height);
                var canvas = split ? new Rect(0, y, w, height) : area;
                var old = panels[i];
                if (old == null || !old.area.equals(area) || !old.canvas.equals(canvas) || old.mode != modes[i]) {
                    panels[i] = new Panel(modes[i], area, canvas);
                    reset = true;
                }
            }
            if (reset) {
                out.append(CSI).append("2J");
                for (Panel panel : panels) if (panel != null) Arrays.fill(panel.previous, null);
            }
            String name = scene == Scenes.NAMES.length ? "Image" : Scenes.NAMES[scene];
            String rate = paused ? "paused" : scene == Scenes.NAMES.length ? "still" : speed + "x" + (fps > 0 ? "  " + fps + " fps" : "");
            line(out, 0, 0, w, BAR, " SHOOTOUT  /  " + name + "   " + rate + (mono ? "   mono" : "   RGB") + (dither ? " + dither" : "") + "   " + w + "x" + h);
            for (int i = 0; i < panels.length; i++) if (panels[i] != null) panels[i].paint(out, i, notes);
            if (split) line(out, cut - 1, 1, 2, BAR, "◀▶");
            line(out, 0, h - 2, w, INFO, split ? " h/l slide  H/L 10%  = center  a auto:" + (autoSlide ? "on" : "off") + "  [ left  ] right  V grid  K Kitty" :
                    " 1-6 zoom   0 grid   V compare   I stats   K Kitty   drag to rotate");
            line(out, 0, h - 1, w, BAR, " <- -> scene   Space pause   Q quit   C color   D dither   +/- speed");
        }
        return out.append(CSI).append("0m").append(CSI).append("?2026l").toString();
    }

    private void drawSource(int cols, int rows) {
        // A shared 8x16 logical grid, capped to bound the animated Kitty stream on large displays.
        double scale = min(1, min(960.0 / (8 * cols), 720.0 / (16 * rows)));
        int w = max(1, (int) (cols * 8 * scale)), h = max(1, (int) (rows * 16 * scale));
        if (source == null || source.getWidth() != w || source.getHeight() != h)
            source = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        if (scene < Scenes.NAMES.length) Scenes.draw(source, scene, time, pitch, yaw);
        else {
            var g = source.createGraphics();
            try {
                g.setColor(new Color(INK));
                g.fillRect(0, 0, w, h);
                double fit = min((double) w / photo.getWidth(), (double) h / photo.getHeight());
                int pw = max(1, (int) round(photo.getWidth() * fit)), ph = max(1, (int) round(photo.getHeight() * fit));
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(photo, (w - pw) / 2, (h - ph) / 2, pw, ph, null);
            } finally { g.dispose(); }
        }
    }

    private record Glyph(int code, int fg, int bg) {}
    private static final String RAMP = " .:;-~=+*#%@";
    private static final String QUADRANTS = " ▘▝▀▖▌▞▛▗▚▐▜▄▙▟█";
    private static final int[] BRAILLE = {1, 8, 2, 16, 4, 32, 64, 128};
    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};

    static int symbol(Mode mode, int mask) {
        return switch (mode) {
            case QUAD -> QUADRANTS.charAt(mask);
            // Unicode omits the already-encoded space, left, right and full blocks.
            case SEXTANT -> switch (mask) {
                case 0 -> ' '; case 21 -> '▌'; case 42 -> '▐'; case 63 -> '█';
                default -> 0x1fb00 + mask - 1 - mask / 21;
            };
            case BRAILLE -> 0x2800 + mask;
            default -> throw new IllegalArgumentException(mode.label);
        };
    }

    private static int luma(int rgb) {
        return (54 * (rgb >> 16 & 255) + 183 * (rgb >> 8 & 255) + 19 * (rgb & 255)) >> 8;
    }

    private final class Panel {
        final Mode mode;
        final Rect area, canvas;
        final Glyph[] previous;
        final int[] samples = new int[8];
        int changed;

        Panel(Mode mode, Rect area, Rect canvas) {
            this.mode = mode;
            this.area = area;
            this.canvas = canvas;
            previous = new Glyph[area.area()];
        }

        void paint(StringBuilder out, int index, int notes) {
            int w = area.width(), h = area.height();
            int px = w * mode.dx, py = h * mode.dy;
            long start = System.nanoTime();
            String payload;
            if (mode == Mode.KITTY) {
                int x = min(source.getWidth() - 1, (area.x() - canvas.x()) * source.getWidth() / canvas.width());
                px = max(1, (area.right() - canvas.x()) * source.getWidth() / canvas.width() - x);
                py = source.getHeight();
                payload = kitty(area, x, px);
                imageVisible = true;
            } else payload = text();
            int bytes = !stats ? 0 : mode == Mode.KITTY ? payload.length() : payload.getBytes(StandardCharsets.UTF_8).length;
            double ms = (System.nanoTime() - start) / 1e6;
            out.append(payload);
            String title = (split && index == right ? "  " : " ") + (index + 1) + " " + mode.label;
            String resolution = px + "x" + py;
            int gap = w - title.length() - resolution.length() - (split && index == left ? 2 : 1);
            if (gap > 0) title += " ".repeat(gap) + resolution;
            line(out, area.x(), area.y() - 1, w, BAR, title);
            if (notes > 0) {
                String load = bytes < 1000 ? bytes + "B" : round(bytes / 1000.0) + "kB";
                String traffic = " " + load + "/f" + (fps == 0 ? "" : "  ~" + round(bytes * (double) fps / 1000) + "kB/s");
                line(out, area.x(), area.bottom(), w, INFO, traffic);
                if (notes == 2) {
                    String changes = mode == Mode.KITTY ? "full RGB" : changed + " cells";
                    line(out, area.x(), area.bottom() + 1, w, INFO, String.format(Locale.ROOT, " %.2fms  %s", ms, changes));
                }
            }
        }

        // Encode changed runs ourselves so byte counts include cursor moves and SGR, not the dashboard.
        String text() {
            var out = new StringBuilder();
            int fg = -1, bg = -1;
            changed = 0;
            for (int y = 0, pos = 0; y < area.height(); y++) {
                boolean move = true;
                for (int x = area.x(); x < area.right(); x++, pos++) {
                    var cell = glyph(x - canvas.x(), y);
                    if (cell.equals(previous[pos])) { move = true; continue; }
                    previous[pos] = cell;
                    if (++changed == 1) out.append(CSI).append("0m");
                    if (move) at(out, x, area.y() + y);
                    move = false;
                    if (cell.fg != fg) color(out, 38, fg = cell.fg);
                    if (cell.bg != bg) color(out, 48, bg = cell.bg);
                    out.appendCodePoint(cell.code);
                }
            }
            return out.toString();
        }

        Glyph glyph(int x, int y) {
            int n = mode.dx * mode.dy;
            int total = 0;
            for (int i = 0; i < n; i++) {
                int sx = x * mode.dx + i % mode.dx, sy = y * mode.dy + i / mode.dx;
                int rgb = average(sx, sy, canvas.width() * mode.dx, canvas.height() * mode.dy);
                int light = luma(rgb);
                if (mono) rgb = light * 0x010101;
                samples[i] = rgb;
                total += light;
            }
            if (mode == Mode.BLOCK) return new Glyph(' ', 0, samples[0]);
            if (mode == Mode.HALF) return new Glyph('▀', samples[0], samples[1]);
            if (mode == Mode.ASCII) {
                int level = clamp(total + noise(x, y), 0, 255);
                return new Glyph(RAMP.charAt(min(RAMP.length() - 1, level / 17)), mono ? 0xffffff : samples[0], INK);
            }
            // A cell has only two colors. Partition by brightness and average both groups.
            int mask = 0, on = 0, r = 0, g = 0, b = 0, dr = 0, dg = 0, db = 0;
            int threshold = mono ? 105 : total / n;
            for (int i = 0; i < n; i++) {
                int rgb = samples[i];
                if (luma(rgb) + noise(2 * x + i % 2, mode.dy * y + i / 2) > threshold) {
                    mask |= mode == Mode.BRAILLE ? BRAILLE[i] : 1 << i;
                    on++;
                    r += rgb >> 16; g += rgb >> 8 & 255; b += rgb & 255;
                } else {
                    dr += rgb >> 16; dg += rgb >> 8 & 255; db += rgb & 255;
                }
            }
            int bright = mono ? 0xffffff : on == 0 ? 0 : Scenes.rgb(r / on, g / on, b / on);
            int off = n - on;
            int dark = mono || off == 0 ? INK : Scenes.rgb(dr / off, dg / off, db / off);
            return new Glyph(symbol(mode, mask), bright, dark);
        }
    }

    private int noise(int x, int y) {
        return dither ? (BAYER[y % 4 * 4 + x % 4] * 2 - 15) * 3 : 0;
    }

    private static void color(StringBuilder out, int code, int rgb) {
        out.append(CSI).append(code).append(";2;").append(rgb >> 16).append(';').append(rgb >> 8 & 255)
                .append(';').append(rgb & 255).append('m');
    }

    private int average(int x, int y, int w, int h) {
        int stride = source.getWidth();
        int[] pixels = ((DataBufferInt) source.getRaster().getDataBuffer()).getData();
        int x0 = x * stride / w, x1 = max(x0 + 1, (x + 1) * stride / w);
        int y0 = y * source.getHeight() / h, y1 = max(y0 + 1, (y + 1) * source.getHeight() / h);
        int r = 0, g = 0, b = 0;
        for (int j = y0; j < y1; j++) for (int i = x0; i < x1; i++) {
            int c = pixels[j * stride + i];
            r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255;
        }
        int count = (x1 - x0) * (y1 - y0);
        return Scenes.rgb(r / count, g / count, b / count);
    }

    private String deleteImage() { return "\033_Ga=d,d=I,i=" + imageId + ",q=2\033\\"; }

    private String kitty(Rect area, int offset, int width) {
        byte[] rgb = new byte[width * source.getHeight() * 3];
        for (int y = 0, n = 0; y < source.getHeight(); y++) for (int x = 0; x < width; x++) {
            int color = source.getRGB(offset + x, y);
            if (mono) color = luma(color) * 0x010101;
            rgb[n++] = (byte) (color >> 16);
            rgb[n++] = (byte) (color >> 8);
            rgb[n++] = (byte) color;
        }
        var out = new StringBuilder();
        at(out, area.x(), area.y());
        String data = Base64.getEncoder().encodeToString(rgb);
        for (int start = 0; start < data.length(); start += 4096) {
            int end = min(start + 4096, data.length());
            out.append("\033_G");
            if (start == 0) out.append("a=T,f=24,C=1,i=" + imageId + ",s=" + width + ",v=" + source.getHeight()
                    + ",c=" + area.width() + ",r=" + area.height() + ",");
            out.append("q=2,m=").append(end < data.length() ? 1 : 0).append(';').append(data, start, end).append("\033\\");
        }
        return out.toString();
    }

    static final class Scenes {
        static final String[] NAMES = {"Donut", "Plasma", "Wireframe cube", "Mandelbrot", "Starfield", "Fire", "Sunset", "Coffee"};

        static int rgb(double r, double g, double b) {
            return (int)clamp(r, 0, 255) << 16 | (int)clamp(g, 0, 255) << 8 | (int)clamp(b, 0, 255);
        }

        static void draw(BufferedImage image, int scene, double t, double pitch, double yaw) {
            int w = image.getWidth(), h = image.getHeight(), size = min(w, h);
            double a = .55 + .72*sin(.87*t) + pitch, b = .65*t + yaw;
            double ca = cos(a), sa = sin(a), cb = cos(b), sb = sin(b);
            if (scene == 0 || scene == 1 || scene == 3 || scene == 5) {
                int[] pixels = ((DataBufferInt)image.getRaster().getDataBuffer()).getData();
                double zoom = 3.2 * exp(4.5*(cos(t*.42) - 1));
                for (int j = 0, k = 0; j < h; j++) {
                    double y = (2.*j+1-h)/size, v = 1.-(double)j/h;
                    for (int i = 0; i < w; i++, k++) {
                        double x = (2.*i+1-w)/size;
                        if (scene == 0) {
                            pixels[k] = donut(x*cb + y*sb, y*cb - x*sb, ca, sa, t);
                        } else if (scene == 1) {
                            double f = sin(5*x+t) + sin(6*y-1.3*t) + sin(4*(x+y)+t)
                                     + sin(9*hypot(x-.6*cos(t), y-.5*sin(t)) - 2*t);
                            pixels[k] = Color.HSBtoRGB((float)(.65+.19*f+.07*t), .88f, (float)(.65+.35*cos(f*2)));
                        } else if (scene == 3) {
                            double cx = -.743643887 + x*zoom*.5, cy = .131825904 + y*zoom*.5;
                            double u = 0, z = 0;
                            int n = 0;
                            while (u*u+z*z < 4 && n < 128) {
                                double next = u*u-z*z+cx;
                                z = 2*u*z+cy; u = next; n++;
                            }
                            pixels[k] = n == 128 ? INK : Color.HSBtoRGB((float)(.57+.034*n), .83f, (float)min(1, .12*n));
                        } else {
                            double p = x + .13*sin(8*v-4*t+3*x) + .05*sin(17*v-7*t+9*x);
                            double heat = 1-1.48*v + v*(.38*sin(13*p+3*t)+.21*sin(31*p-5*t)+.16*cos(59*p+7*t));
                            pixels[k] = rgb(9+490*max(0,heat), 14+400*max(0,heat-.34), 27+970*max(0,heat-.79));
                        }
                    }
                }
                return;
            }
            Graphics2D g = image.createGraphics();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(new Color(INK)); g.fillRect(0, 0, w, h);
                g.translate(w*.5, h*.5);
                g.scale(size/500., size/500.);
                int width = (int)ceil(250.*w/size), height = (int)ceil(250.*h/size);
                if (scene == 2) {
                    int[] px = new int[8], py = new int[8];
                    g.setStroke(new BasicStroke(9, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    for (int i = 0; i < 8; i++) {
                        double x = (i&1)*2-1, y = (i&2)-1, z = (i&4)*.5-1;
                        double d = z*cb-x*sb, scale = 630/(5-y*sa-d*ca);
                        px[i] = (int)((x*cb+z*sb)*scale); py[i] = (int)((y*ca-d*sa)*scale);
                        for (int bit = 1; bit <= 4; bit *= 2) if ((i&bit) != 0) {
                            g.setColor(Color.getHSBColor(.44f+.12f*bit, .8f, 1));
                            g.drawLine(px[i], py[i], px[i-bit], py[i-bit]);
                        }
                    }
                } else if (scene == 4) {
                    g.rotate(t*.1+yaw);
                    var random = new java.util.Random(37);
                    for (int i = 0; i < 850; i++) {
                        double depth = 1.03-(random.nextDouble()+t*.38)%1;
                        double x = (random.nextDouble()-.5)*width/depth, y = (random.nextDouble()-.5)*height/depth;
                        double trail = 1+.08/depth;
                        g.setColor(Color.getHSBColor(.48f+.35f*(i%7)/7, .55f, (float)min(1, 1.25-depth)));
                        g.setStroke(new BasicStroke((float)(1+2/depth), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        g.drawLine((int)x, (int)y, (int)(trail*x), (int)(trail*y));
                    }
                } else if (scene == 6) {
                    g.setPaint(new java.awt.GradientPaint(0,-230,new Color(INK),0,65,new Color(0xfa3989)));
                    g.fillRect(-width,-height,2*width,height+65);
                    g.setPaint(new java.awt.GradientPaint(0,-170,new Color(0xfff593),0,50,new Color(0xff612f)));
                    g.fillOval(-114,-170,228,228);
                    for (int layer = 0; layer < 3; layer++) {
                        g.setColor(new Color(0x632672-layer*0x24102a));
                        var ridge = new java.awt.Polygon();
                        ridge.addPoint(-width,70);
                        for (int x = -width; x <= width; x++) {
                            double u = .014*x+t*(layer+1)*.23+layer*7;
                            int y = (int)(-25+layer*39+35*sin(u)+16*sin(2.7*u)+6*sin(8*u));
                            ridge.addPoint(x,min(y,70));
                        }
                        ridge.addPoint(width,70);
                        g.fillPolygon(ridge);
                    }
                    for (int y = 70; y < height; y += 6) {
                        int r = (int)(13+.34*(y-70)+14*sin(23*y+3*t));
                        g.setColor(new Color(0xff9662));
                        g.fillRect((int)(18*sin(y+2*t))-r,y,2*r,3);
                    }
                } else {
                    g.setColor(new Color(0x5076d8)); g.fillOval(-196,109,392,76);
                    g.setStroke(new BasicStroke(25)); g.setColor(new Color(0x84e4ff));
                    g.drawOval(81,-34,113,119);
                    g.setPaint(new java.awt.GradientPaint(-102,0,Color.WHITE,112,0,new Color(0x44bde8)));
                    g.fillRoundRect(-142,-53,284,200,158,158); g.fillRect(-142,-53,284,88);
                    g.setColor(Color.WHITE); g.fillOval(-142,-94,284,82);
                    g.setColor(new Color(0x733211)); g.fillOval(-127,-80,254,62);
                    g.setColor(new Color(0xffba57)); g.fillOval(-79,-69,158,39);
                    g.setStroke(new BasicStroke(11, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    for (int i = -1; i <= 1; i++) {
                        int last = i*62;
                        for (int j = 1; j <= 34; j++) {
                            int x = i*62+(int)(15*sin(j*.23-2*t+i));
                            g.setColor(new Color(225,245,255,210-6*j));
                            g.drawLine(last,-89-4*j,x,-93-4*j); last = x;
                        }
                    }
                }
            } finally { g.dispose(); }
        }

        static int donut(double x, double y, double ca, double sa, double t) {
            // March from the bounding sphere to the tube, in the ring's local coordinates.
            double z2 = .99-x*x-y*y;
            if (z2 <= 0) return INK;
            double z = sqrt(z2);
            for (int i = 0; i < 40 && z > -1; i++) {
                double v = y*ca+z*sa, w = z*ca-y*sa, r = sqrt(x*x+v*v);
                double d = sqrt((r-.665)*(r-.665)+w*w)-.33;
                if (d < .0006) {
                    double nx = x*(r-.665)/(r*.33), ny = v*(r-.665)/(r*.33), nz = w/.33;
                    double up = ny*ca-nz*sa, front = ny*sa+nz*ca;
                    double light = .31+.68*max(0, -.38*nx-.62*up+.68*front);
                    double shine = 210*pow(max(0, -.21*nx-.34*up+.916*front), 32)+75*pow(1-front, 4);
                    double hue = atan2(v,x)/(2*PI)+.17*t+.08*nz;
                    int c = Color.HSBtoRGB((float)hue, .91f, (float)light);
                    return rgb((c>>16&255)+shine, (c>>8&255)+shine, (c&255)+shine);
                }
                z -= d;
            }
            return INK;
        }
    }
}
