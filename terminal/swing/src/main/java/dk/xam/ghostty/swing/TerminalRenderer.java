package dk.xam.ghostty.swing;

import dk.xam.ghostty.vt.CellStyle;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.terminal.SelectionColors;
import dk.xam.ghostty.vt.Cursor;
import dk.xam.ghostty.vt.RenderColors;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.TerminalRow;
import dk.xam.ghostty.vt.Underline;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/** Paints successive captures of one render state, including into a headless image. */
public final class TerminalRenderer {
    private final RenderState state;
    private final Font[] faces = new Font[4];
    private final Font[] fallback = new Font[4];
    final int width, height;
    private final int ascent;
    SelectionColors selectionColors = SelectionColors.INVERSE;
    private BufferedImage image;
    private final KittyImages images = new KittyImages();
    private double scale;

    public TerminalRenderer(RenderState state, FontMetrics metrics) {
        this.state = state;
        width = metrics.charWidth('M');
        height = metrics.getHeight();
        ascent = metrics.getAscent();
        var logical = new Font(Font.MONOSPACED, Font.PLAIN, 1).deriveFont(metrics.getFont().getSize2D());
        for (int i = 0; i < faces.length; i++) {
            faces[i] = metrics.getFont().deriveFont(i);
            fallback[i] = logical.deriveFont(i);
        }
    }

    public void invalidate() {
        image = null;
        images.clear();
    }

    /** Paint the latest complete frame at the origin. Retry after a second if synchronized output stalls. */
    public void paint(Graphics2D target) {
        paint(target, null);
    }

    // Only hide the cursor that started the blink; movement must be visible immediately.
    boolean paint(Graphics2D target, Cursor hidden) {
        boolean ready = state.updateIfReady();
        if (!ready && image == null) return false;
        var colors = state.colors();
        int w = width * state.columns(), h = height * state.rows();
        if (ready) updateRows(target, colors, w, h);
        target.drawImage(image, 0, 0, w, h, null);
        images.paint(target, state, width, height);
        paintCursor(target, hidden, colors);
        return ready;
    }

    private void updateRows(Graphics2D target, RenderColors colors, int w, int h) {
        double zoom = Math.max(1, target.getTransform().getScaleX());
        int pixelsX = (int) Math.ceil(w * zoom), pixelsY = (int) Math.ceil(h * zoom);
        boolean full = image == null || scale != zoom || image.getWidth() != pixelsX || image.getHeight() != pixelsY;
        if (full) {
            scale = zoom;
            image = new BufferedImage(pixelsX, pixelsY, BufferedImage.TYPE_INT_RGB);
        }
        var g = image.createGraphics();
        try {
            g.scale(scale, scale);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            if (full) state.forEachRow(row -> paintRow(g, row, colors));
            else state.forEachDirtyRow(row -> paintRow(g, row, colors));
        } finally {
            g.dispose();
        }
        state.clean();
    }

    private void paintCursor(Graphics2D target, Cursor hidden, RenderColors colors) {
        // Keep the cursor out of the cache so movement doesn't leave a trail.
        var cursor = state.cursor();
        if (cursor.visible() && cursor.inViewport() && !(cursor.blinking() && cursor.equals(hidden))) {
            var overlay = target.create();
            try {
                overlay.setColor(new Color(colors.cursor().orElse(colors.foreground())));
                int x = cursor.x() * width, y = cursor.y() * height;
                switch (cursor.style()) {
                    case BAR -> overlay.fillRect(x, y, 2, height);
                    case UNDERLINE -> overlay.fillRect(x, y + height - 2, width, 2);
                    default -> overlay.drawRect(x, y, width - 1, height - 1);
                }
            } finally {
                overlay.dispose();
            }
        }
    }

    private void paintRow(Graphics2D g, TerminalRow row, RenderColors colors) {
        int y = row.index() * height;
        g.setClip(0, y, row.columns() * width, height);
        g.setColor(new Color(colors.background()));
        g.fillRect(0, y, row.columns() * width, height);
        row.forEachCell(cell -> {
            var span = cell.width();
            if (span == CellWidth.SPACER_TAIL || span == CellWidth.SPACER_HEAD) return;
            int x = cell.column() * width, w = span == CellWidth.WIDE ? width * 2 : width;
            int flags = cell.styleFlags();
            int fg = cell.foregroundRgb(), bg = cell.backgroundRgb();
            if (fg < 0) fg = colors.foreground();
            if (bg < 0) bg = colors.background();
            if ((flags & CellStyle.INVERSE) != 0) {
                int swap = fg;
                fg = bg;
                bg = swap;
            }
            if (cell.selected()) {
                fg = selectionColors.foreground(colors);
                bg = selectionColors.background(colors);
            }
            if (bg != colors.background()) {
                g.setColor(new Color(bg));
                g.fillRect(x, y, w, height);
            }
            if ((flags & CellStyle.INVISIBLE) != 0) return;
            g.setColor(new Color(fg));
            // Kitty placeholder runs are painted by the image overlay.
            if (cell.hasText() && cell.codePoint() != 0x10eeee) {
                int style = flags & (CellStyle.BOLD | CellStyle.ITALIC);
                String text = cell.text();
                Font face = faces[style];
                // Keep a grapheme together and retain Java2D's composite fallback for missing glyphs.
                if (face.canDisplayUpTo(text) >= 0 && fallback[style].canDisplayUpTo(text) < 0) {
                    face = fallback[style];
                }
                g.setFont(face);
                g.drawString(text, x, y + ascent);
            }
            if (CellStyle.underline(flags) != Underline.NONE) g.fillRect(x, y + ascent + 1, w, 1);
            if ((flags & CellStyle.STRIKETHROUGH) != 0) g.fillRect(x, y + height / 2, w, 1);
        });
    }
}
