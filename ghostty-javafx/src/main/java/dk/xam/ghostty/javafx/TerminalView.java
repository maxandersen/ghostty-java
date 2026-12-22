package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.CellStyle;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderColors;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.TerminalRow;
import dk.xam.ghostty.vt.Underline;
import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.geometry.VPos;
import javafx.scene.input.Clipboard;
import javafx.scene.Group;
import javafx.scene.canvas.Canvas;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.FontPosture;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Fixed-grid output view. The host owns the terminal and calls refresh on the FX thread
 * after writes or resizes. Closing this view releases only its render state and canvas.
 */
public final class TerminalView extends Group implements AutoCloseable {
    private final Canvas canvas = new Canvas();
    private final Rectangle cursor = new Rectangle();
    private final RenderState state;
    private final GhosttyTerminal terminal;
    private TerminalMouse mouse;
    private AnimationTimer retry;
    private EmojiRenderer emoji;
    private final Font[] fonts = new Font[4];
    private double width, height;
    private boolean repaintAll;
    private record PasteTarget(Consumer<byte[]> send, Predicate<String> confirmUnsafe) {}
    private PasteTarget pasteTarget;
    private BiConsumer<Clipboard, Consumer<String>> pasteHandler;

    /** Configure on the FX thread. Replacing the destination cancels pending pastes. */
    public void setPasteTarget(Consumer<byte[]> send, Predicate<String> confirmUnsafe) {
        pasteTarget = new PasteTarget(java.util.Objects.requireNonNull(send),
                java.util.Objects.requireNonNull(confirmUnsafe));
    }

    /** Read formats immediately on the FX thread. Complete with text on any thread,
     * or omit completion to cancel. A null handler restores plain text paste. */
    public void setPasteHandler(BiConsumer<Clipboard, Consumer<String>> handler) {
        pasteHandler = handler;
    }

    public void pasteClipboard() {
        paste(Clipboard.getSystemClipboard());
    }

    /** Accept a clipboard or dragboard on the FX thread while its contents are valid. */
    public void paste(Clipboard source) {
        var target = pasteTarget;
        if (target == null || terminal.isClosed()) return;
        if (pasteHandler == null) {
            if (source.hasString()) pasteText(source.getString());
        } else {
            pasteHandler.accept(source, text -> {
                if (Platform.isFxApplicationThread()) deliver(target, text);
                else Platform.runLater(() -> deliver(target, text));
            });
        }
    }

    /** Apply the same safety and bracketed-paste policy to host-supplied text on the FX thread. */
    public void pasteText(String text) {
        deliver(pasteTarget, text);
    }

    private void deliver(PasteTarget target, String text) {
        if (target == null || target != pasteTarget || text == null || text.isEmpty() || terminal.isClosed()) return;
        // A modal confirmation can close or retarget the view through a nested event loop.
        var bytes = terminal.input().encodePaste(text, value ->
                target.confirmUnsafe.test(value) && target == pasteTarget && !terminal.isClosed());
        if (bytes.length > 0) target.send.accept(bytes);
    }

    /** Opt into shared color emoji shaping, or pass null to restore JavaFX text. */
    public void setEmojiRenderer(EmojiRenderer renderer) {
        if (emoji == renderer) return;
        emoji = renderer;
        repaintAll = true;
        refresh();
    }

    public TerminalView(GhosttyTerminal terminal, Font font) {
        this.terminal = terminal;
        canvas.getGraphicsContext2D().setTextBaseline(VPos.CENTER);
        cursor.setHeight(2);
        getChildren().addAll(canvas, cursor);
        state = terminal.createRenderState();
        try {
            setFont(font);
        } catch (RuntimeException | Error failure) {
            state.close();
            throw failure;
        }
    }

    /** Remeasure and repaint the current grid. The host still owns PTY and grid resizing. */
    public void setFont(Font font) {
        if (font.equals(fonts[0])) return;
        var sample = new Text("M");
        sample.setFont(font);
        width = Math.max(1, Math.round(sample.getLayoutBounds().getWidth()));
        height = Math.max(1, Math.round(sample.getLayoutBounds().getHeight()));
        fonts[0] = font;
        fonts[1] = Font.font(font.getFamily(), FontWeight.BOLD, font.getSize());
        fonts[2] = Font.font(font.getFamily(), FontPosture.ITALIC, font.getSize());
        fonts[3] = Font.font(font.getFamily(), FontWeight.BOLD, FontPosture.ITALIC, font.getSize());
        repaintAll = true;
        refresh();
    }

    public double cellWidth() { return width; }
    public double cellHeight() { return height; }

    /** Lazily enable mouse encoding for hosts that forward pointer events. */
    public TerminalMouse mouse() {
        if (mouse == null) {
            mouse = new TerminalMouse(terminal, this::refresh);
            mouse.resize((int) canvas.getWidth(), (int) canvas.getHeight(), (int) width, (int) height);
        }
        return mouse;
    }

    /** Coalesce synchronized writes and retry even if a stalled application goes silent. */
    public void refresh() {
        if (state.updateIfReady()) {
            paintFrame();
        } else if (retry == null) {
            // A view first attached mid-hold still needs a grid for layout and input.
            if (canvas.getWidth() == 0) {
                canvas.setWidth(terminal.columns() * width);
                canvas.setHeight(terminal.rows() * height);
                cursor.setVisible(false);
            }
            retry = new AnimationTimer() {
                @Override public void handle(long now) {
                    if (terminal.isClosed()) stopRetry();
                    else refresh();
                }
            };
            retry.start();
        }
    }

    /** Publish the final frame at EOF, even if the application exited mid-hold. */
    public void finishOutput() {
        state.update();
        paintFrame();
    }

    private void stopRetry() {
        if (retry != null) {
            retry.stop();
            retry = null;
        }
    }

    private void paintFrame() {
        stopRetry();
        var colors = state.colors();
        double w = width * state.columns(), h = height * state.rows();
        if (repaintAll || canvas.getWidth() != w || canvas.getHeight() != h) {
            repaintAll = false;
            cursor.setWidth(width);
            canvas.setWidth(w);
            canvas.setHeight(h);
            if (mouse != null) mouse.resize((int) w, (int) h, (int) width, (int) height);
            state.forEachRow(row -> paint(row, colors));
        } else {
            state.forEachDirtyRow(row -> paint(row, colors));
        }
        // Keep the cursor out of the text layer: cursor-only moves need not dirty the old row.
        var position = state.cursor();
        cursor.setVisible(position.visible() && position.inViewport());
        if (cursor.isVisible()) {
            cursor.setFill(rgb(colors.cursor().orElse(colors.foreground())));
            cursor.setX(position.x() * width);
            cursor.setY((position.y() + 1) * height - cursor.getHeight());
        }
        state.clean();
    }

    private void paint(TerminalRow row, RenderColors colors) {
        var g = canvas.getGraphicsContext2D();
        double y = row.index() * height;
        g.setFill(rgb(colors.background()));
        g.fillRect(0, y, canvas.getWidth(), height);
        row.forEachCell(cell -> {
            var span = cell.width();
            if (span == CellWidth.SPACER_TAIL || span == CellWidth.SPACER_HEAD) return;
            int flags = cell.styleFlags();
            double x = cell.column() * width;
            double size = span == CellWidth.WIDE ? 2 * width : width;
            int fg = cell.foregroundRgb(), bg = cell.backgroundRgb();
            if (fg < 0) fg = colors.foreground();
            if (bg < 0) bg = colors.background();
            if ((flags & CellStyle.INVERSE) != 0) {
                int swap = fg;
                fg = bg;
                bg = swap;
            }
            if (cell.selected()) {
                fg = colors.background();
                bg = colors.foreground();
            }
            if (bg != colors.background()) {
                g.setFill(rgb(bg));
                g.fillRect(x, y, size, height);
            }
            if ((flags & CellStyle.INVISIBLE) != 0) return;
            if (cell.hasText()) {
                var text = cell.text();
                g.setFill(rgb(fg));
                if (!drawSpecial(text, x, y, size)) {
                    g.setFont(fonts[flags & (CellStyle.BOLD | CellStyle.ITALIC)]);
                    g.fillText(text, x, y + height / 2, size);
                }
            }
            boolean underline = CellStyle.underline(flags) != Underline.NONE;
            boolean strike = (flags & CellStyle.STRIKETHROUGH) != 0;
            if (underline || strike) {
                g.setFill(rgb(fg));
                if (underline) g.fillRect(x, y + height - 2, size, 1);
                if (strike) g.fillRect(x, y + Math.floor(height / 2), size, 1);
            }
        });
    }

    private boolean drawSpecial(String text, double x, double y, double size) {
        if (text.length() == 1) return text.charAt(0) >= '─'
                && CellGraphics.draw(canvas.getGraphicsContext2D(), text.charAt(0), x, y, size, height);
        if (emoji == null) return false;
        int first = text.codePointAt(0);
        if (text.length() == Character.charCount(first) || !Character.isEmoji(first)
                || text.indexOf('\uFE0E') >= 0) return false;
        return emoji.draw(canvas.getGraphicsContext2D(), text, x, y, size, height);
    }

    private int lastRgb = -1;
    private Color lastColor;

    private Color rgb(int value) {
        if (lastRgb == value) return lastColor;
        lastRgb = value;
        return lastColor = Color.rgb((value >> 16) & 255, (value >> 8) & 255, value & 255);
    }

    @Override public void close() {
        stopRetry();
        if (mouse != null) mouse.reset();
        pasteTarget = null;
        pasteHandler = null;
        emoji = null;
        state.close();
        canvas.setWidth(0);
        canvas.setHeight(0);
        getChildren().clear();
    }
}
