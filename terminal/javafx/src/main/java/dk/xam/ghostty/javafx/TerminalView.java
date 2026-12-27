package dk.xam.ghostty.javafx;

import dk.xam.ghostty.terminal.KittyPlacements;
import dk.xam.ghostty.terminal.TerminalSize;
import dk.xam.ghostty.vt.CellStyle;
import dk.xam.ghostty.vt.CellWidth;
import dk.xam.ghostty.vt.Cursor;
import dk.xam.ghostty.vt.CursorStyle;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.ImagePlacement;
import dk.xam.ghostty.vt.KittyImage;
import dk.xam.ghostty.vt.RenderColors;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.TerminalRow;
import dk.xam.ghostty.vt.TerminalColor;
import dk.xam.ghostty.vt.Underline;
import javafx.animation.AnimationTimer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.css.CssMetaData;
import javafx.css.SimpleStyleableDoubleProperty;
import javafx.css.Styleable;
import javafx.css.StyleablePropertyFactory;
import javafx.event.EventHandler;
import javafx.geometry.VPos;
import javafx.scene.input.Clipboard;
import javafx.scene.input.InputEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.Group;
import javafx.scene.layout.Region;
import javafx.scene.canvas.Canvas;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

import javafx.util.Duration;

import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.DoubleFunction;
import java.util.function.Predicate;

/**
 * Resizable terminal grid. The host owns the terminal and calls refresh on the FX thread
 * after writes or resizes. Closing this view releases only its render state and canvas.
 */
public final class TerminalView extends Region implements AutoCloseable {
    private static final StyleablePropertyFactory<TerminalView> CSS =
            new StyleablePropertyFactory<>(Region.getClassCssMetaData());
    private static final CssMetaData<TerminalView, Number> CELL_WIDTH_ADJUST =
            CSS.createSizeCssMetaData("-gt-cell-width-adjust", v -> v.widthAdjust, 0);
    private static final CssMetaData<TerminalView, Number> CELL_HEIGHT_ADJUST =
            CSS.createSizeCssMetaData("-gt-cell-height-adjust", v -> v.heightAdjust, 0);
    private static final CssMetaData<TerminalView, Number> BASELINE_OFFSET =
            CSS.createSizeCssMetaData("-gt-baseline-offset", v -> v.baselineOffset, 0);
    private static final CssMetaData<TerminalView, Number> CURSOR_THICKNESS =
            CSS.createSizeCssMetaData("-gt-cursor-thickness", v -> v.cursorThickness, 2);
    private static final CssMetaData<TerminalView, Number> DECORATION_THICKNESS =
            CSS.createSizeCssMetaData("-gt-decoration-thickness", v -> v.decorationThickness, 1);
    private static final CssMetaData<TerminalView, Number> UNDERLINE_OFFSET =
            CSS.createSizeCssMetaData("-gt-underline-offset", v -> v.underlineOffset, 0);
    private static final CssMetaData<TerminalView, Number> BOX_THICKNESS =
            CSS.createSizeCssMetaData("-gt-box-thickness", v -> v.boxThickness, 0);

    public static List<CssMetaData<? extends Styleable, ?>> getClassCssMetaData() {
        return CSS.getCssMetaData();
    }

    @Override public List<CssMetaData<? extends Styleable, ?>> getCssMetaData() {
        return getClassCssMetaData();
    }

    private final SimpleStyleableDoubleProperty widthAdjust = metric(CELL_WIDTH_ADJUST);
    private final SimpleStyleableDoubleProperty heightAdjust = metric(CELL_HEIGHT_ADJUST);
    private final SimpleStyleableDoubleProperty baselineOffset = metric(BASELINE_OFFSET);
    private final SimpleStyleableDoubleProperty cursorThickness = metric(CURSOR_THICKNESS);
    private final SimpleStyleableDoubleProperty decorationThickness = metric(DECORATION_THICKNESS);
    private final SimpleStyleableDoubleProperty underlineOffset = metric(UNDERLINE_OFFSET);
    private final SimpleStyleableDoubleProperty boxThickness = metric(BOX_THICKNESS);

    private SimpleStyleableDoubleProperty metric(CssMetaData<TerminalView, Number> key) {
        return new SimpleStyleableDoubleProperty(key, this, key.getProperty(), key.getInitialValue(this).doubleValue()) {
            @Override protected void invalidated() {
                updateMetrics();
                requestLayout();
            }
        };
    }

    private final Group grid = new Group();
    private double fraction, viewportHeight;
    private long fractionalRow;

    /** Opt into fractional trackpad scrolling and animated wheel notches for local history. */
    public void setSmoothScrolling(boolean enabled) {
        mouse().smoothScroll(enabled ? this::scrollBy : null);
        if (!enabled && fraction != 0) {
            fraction = 0;
            state.setOverscanBelow(0);
            refresh();
        }
    }

    /** Scroll by logical rows, positive toward live output. The partial row is local to this view. */
    public void scrollBy(double rows) {
        if (!Double.isFinite(rows)) throw new IllegalArgumentException("non-finite scroll distance");
        if (state.isClosed()) throw new IllegalStateException("view is closed");
        if (rows == 0) return;
        var history = terminal.scrollback();
        var bar = history.scrollbar();
        double start = bar.offset() + (fractionalRow == bar.offset() ? fraction : 0);
        double target = Math.clamp(start + rows, 0, bar.total() - bar.length());
        if (start == target && fraction == 0) return;
        fractionalRow = (long) target;
        fraction = target - fractionalRow;
        if (fraction < 1e-8) fraction = 0;
        else if (1 - fraction < 1e-8) { fraction = 0; fractionalRow++; }
        state.setOverscanBelow(fraction == 0 ? 0 : 1);
        if (fractionalRow != bar.offset()) history.scrollBy(fractionalRow - bar.offset());
        refresh();
    }

    /** Logical pixels clipped from the top of the first row, for host hit testing. */
    public double scrollOffset() { return -grid.getTranslateY(); }
    private boolean autoResize = true;
    private boolean usePhysicalPixels = true;
    private double outputScaleX = 1, outputScaleY = 1;
    private TerminalSize fitted;
    private Consumer<TerminalSize> onTerminalResize;

    public boolean isPhysicalPixels() { return usePhysicalPixels; }

    /** Physical pixels by default. Disable for logical pixel reports. Layout always uses logical units. */
    public void setPhysicalPixels(boolean enabled) {
        if (usePhysicalPixels == enabled) return;
        usePhysicalPixels = enabled;
        requestLayout();
    }

    void outputScaleChanged(double x, double y) {
        outputScaleX = x;
        outputScaleY = y;
        if (usePhysicalPixels && autoResize) requestLayout();
    }

    public boolean isAutoResize() { return autoResize; }

    /** Disable for recordings or sessions whose grid is controlled elsewhere. */
    public void setAutoResize(boolean enabled) {
        if (autoResize == enabled) return;
        autoResize = enabled;
        if (mouse != null) resizeMouse();
        fitted = null;
        requestLayout();
    }

    /** Called on the FX thread after fitting the model, including the first non-empty layout. */
    public void setOnTerminalResize(Consumer<TerminalSize> listener) {
        onTerminalResize = listener;
    }

    @Override protected double computePrefWidth(double h) {
        return snappedLeftInset() + canvas.getWidth() + snappedRightInset();
    }

    @Override protected double computePrefHeight(double w) {
        return snappedTopInset() + viewportHeight + snappedBottomInset();
    }

    @Override protected void layoutChildren() {
        if (state.isClosed() || terminal.isClosed()) return;
        double x = snappedLeftInset(), y = snappedTopInset();
        grid.setLayoutX(x);
        grid.setLayoutY(y);
        if (mouse != null) mouse.origin(x, y - scrollOffset());
        double w = getWidth() - x - snappedRightInset();
        double h = getHeight() - y - snappedBottomInset();
        if (autoResize && w > 0 && h > 0) {
            int cols = Math.clamp((int) (w / width), 1, 65535);
            int rows = Math.clamp((int) (h / height), 1, 65535);
            var size = TerminalSize.scaled(cols, rows, width, height,
                    usePhysicalPixels ? outputScaleX : 1, usePhysicalPixels ? outputScaleY : 1);
            if (!size.equals(fitted)) {
                size.applyTo(terminal);
                fitted = size;
                refresh();
                if (onTerminalResize != null) onTerminalResize.accept(fitted);
            }
        }
        if (repaintAll) refresh();
        // An unattached, unsized view still produces a full-grid snapshot.
        boolean laidOut = getScene() != null || getWidth() > 0 || getHeight() > 0;
        grid.setVisible(!laidOut || (w > 0 && h > 0));
        if (scrollOffset() != 0 || laidOut && grid.isVisible() && (w < canvas.getWidth() || h < viewportHeight)) {
            var clip = grid.getClip() instanceof Rectangle r ? r : new Rectangle();
            clip.setY(scrollOffset());
            clip.setWidth(laidOut ? Math.max(0, w) : canvas.getWidth());
            clip.setHeight(laidOut ? Math.clamp(h, 0, viewportHeight) : viewportHeight);
            grid.setClip(clip);
        } else grid.setClip(null);
    }

    void addOverlay(javafx.scene.Node overlay) { grid.getChildren().add(overlay); }

    private final Canvas canvas = new Canvas();
    private static final int KITTY_PLACEHOLDER = 0x10eeee;
    private Canvas images;
    private long placementGeneration;
    private static final int MAX_TEXTURES = 128;
    private static final long MAX_TEXTURE_BYTES = 16L << 20;
    record Texture(long generation, WritableImage image) {}
    private Map<Integer, Texture> previousTextures = Map.of();

    Texture cachedTexture(int id) { return previousTextures.get(id); }
    private final Rectangle cursor = new Rectangle();
    private final Text cursorGlyph = new Text();
    private final Rectangle glyphClip = new Rectangle();
    private final BitSet blinkingRows = new BitSet();
    private Timeline blink;
    private boolean blinkOff;
    private Cursor position;
    private RenderColors colors;
    private final RenderState state;
    private final GhosttyTerminal terminal;
    private TerminalMouse mouse;
    private Consumer<byte[]> mouseTarget;
    private TerminalLinks links;
    private AnimationTimer retry;
    private EmojiRenderer emoji;
    private TerminalFonts fonts;
    private DoubleFunction<TerminalFonts> fontResolver;
    private GlyphFontResolver glyphFontResolver;
    private double fontWidth, fontHeight;
    private double width, height, textY, lineWidth, cursorWidth, underlineY, ruleWidth;
    private boolean repaintAll;
    private int selectionForeground = -1, selectionBackground = -1;

    /** Selected text and background as 0xRRGGBB; -1 uses the inverse terminal default. */
    public void setSelectionColors(int foreground, int background) {
        if (foreground < -1 || foreground > 0xffffff || background < -1 || background > 0xffffff)
            throw new IllegalArgumentException("Expected RGB or -1");
        if (foreground == selectionForeground && background == selectionBackground) return;
        selectionForeground = foreground;
        selectionBackground = background;
        repaintAll = true;
        refresh();
    }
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

    public TerminalView(GhosttyTerminal terminal) {
        this(terminal, TerminalFonts.DEFAULT_SIZE, TerminalFonts::defaults);
    }

    public TerminalView(GhosttyTerminal terminal, Font font) {
        this(terminal, font.getSize(), fixedFace(font));
    }

    /** Resolve all faces on the FX thread at construction and on zoom, never during paint. */
    public TerminalView(GhosttyTerminal terminal, double size, DoubleFunction<TerminalFonts> fontResolver) {
        this.terminal = terminal;
        getStyleClass().add("terminal-view");
        this.fontResolver = fontResolver;
        canvas.getGraphicsContext2D().setTextBaseline(VPos.CENTER);
        cursor.setStrokeType(javafx.scene.shape.StrokeType.INSIDE);
        cursorGlyph.setTextOrigin(VPos.CENTER);
        cursorGlyph.setClip(glyphClip);
        cursorGlyph.setVisible(false);
        grid.setManaged(false);
        grid.getChildren().addAll(canvas, cursor, cursorGlyph);
        getChildren().add(grid);
        focusedProperty().addListener(_ -> updateBlink());
        sceneProperty().addListener(_ -> updateBlink());
        var window = sceneProperty().flatMap(javafx.scene.Scene::windowProperty);
        window.flatMap(javafx.stage.Window::outputScaleXProperty).addListener((_, _, x) ->
                outputScaleChanged(x == null ? 1 : x.doubleValue(), outputScaleY));
        window.flatMap(javafx.stage.Window::outputScaleYProperty).addListener((_, _, y) ->
                outputScaleChanged(outputScaleX, y == null ? 1 : y.doubleValue()));
        visibleProperty().addListener(_ -> updateBlink());
        state = terminal.createRenderState();
        try {
            setFontSize(size);
        } catch (RuntimeException | Error failure) {
            state.close();
            throw failure;
        }
    }

    private static DoubleFunction<TerminalFonts> fixedFace(Font font) {
        return size -> TerminalFonts.of(size == font.getSize() ? font : new Font(font.getName(), size));
    }

    public TerminalFonts fonts() { return fonts; }

    @FunctionalInterface
    public interface GlyphFontResolver {
        /** Map the first code point of a cluster to a cached face, or null for normal rendering.
         * Called during painting: do not block, discover fonts or modify the terminal here. */
        Font resolve(int codePoint, Font styledFace);
    }

    /** Override drawing for selected code points without changing grid metrics. Null clears the mapping. */
    public void setGlyphFontResolver(GlyphFontResolver resolver) {
        glyphFontResolver = resolver;
        repaintAll = true;
        refresh();
    }

    private Font mappedFont(String text, Font styledFace) {
        return glyphFontResolver == null ? null : glyphFontResolver.resolve(text.codePointAt(0), styledFace);
    }

    /** Replace the discovery policy with a specific regular face and its siblings. */
    public void setFont(Font font) {
        fontResolver = fixedFace(font);
        setFontSize(font.getSize());
    }

    /** Remeasure and repaint the current grid. Layout refits the grid unless auto-resize is disabled. */
    public void setFontSize(double size) {
        if (!Double.isFinite(size) || size <= 0) throw new IllegalArgumentException("Invalid font size");
        var resolved = fontResolver.apply(size);
        if (resolved.equals(fonts)) return;
        var font = resolved.regular();
        var sample = new Text("M");
        sample.setFont(font);
        fontWidth = sample.getLayoutBounds().getWidth();
        fontHeight = sample.getLayoutBounds().getHeight();
        fonts = resolved;
        updateMetrics();
        requestLayout();
        refresh();
    }

    private void updateMetrics() {
        width = Math.max(1, Math.round(fontWidth + widthAdjust.get()));
        height = Math.max(1, Math.round(fontHeight + heightAdjust.get()));
        textY = height / 2 + baselineOffset.get();
        cursorWidth = Math.max(1, Math.round(cursorThickness.get()));
        lineWidth = Math.clamp(Math.round(decorationThickness.get()), 1, height);
        underlineY = Math.clamp(height - lineWidth - 1 + Math.round(underlineOffset.get()), 0, height - lineWidth);
        ruleWidth = Math.max(1, Math.round(boxThickness.get() > 0 ? boxThickness.get() : height / 18));
        repaintAll = true;
    }

    public double cellWidth() { return width; }
    public double cellHeight() { return height; }

    /** Lazy link hit testing; the host chooses gestures and activation policy. */
    public TerminalLinks links() {
        if (links == null) links = new TerminalLinks(this, state);
        return links;
    }

    /** Forward application mouse reports, reserving Shift for local selection and history. Null disables forwarding. */
    public void setMouseTarget(Consumer<byte[]> send) {
        if (mouse != null) mouse.reset();
        if (mouseTarget == null && send != null) {
            mouse();
            addEventHandler(MouseEvent.ANY, forwardPointer);
            addEventHandler(ScrollEvent.SCROLL, forwardScroll);
        } else if (mouseTarget != null && send == null) {
            removeEventHandler(MouseEvent.ANY, forwardPointer);
            removeEventHandler(ScrollEvent.SCROLL, forwardScroll);
        }
        mouseTarget = send;
    }

    private final EventHandler<MouseEvent> forwardPointer = event -> {
        if (event.isConsumed()) return;
        var bytes = mouse.encode(event, event.isShiftDown());
        if (bytes == null && mouse.select(event)) {
            refresh();
            event.consume();
        } else forward(event, bytes);
    };

    private final EventHandler<ScrollEvent> forwardScroll = event -> {
        var bytes = mouse.encode(event, event.isShiftDown());
        if (bytes != null && bytes.length == 0) refresh();
        forward(event, bytes);
    };

    private void forward(InputEvent event, byte[] bytes) {
        if (bytes == null) return;
        if (bytes.length > 0) mouseTarget.accept(bytes);
        event.consume();
    }

    private void resizeMouse() {
        // Map clicks to the same grid pixels used by Kitty placements.
        boolean sharedPixels = position != null && (!autoResize || usePhysicalPixels);
        int cw = sharedPixels ? state.cellWidthPx() : 0;
        int ch = sharedPixels ? state.cellHeightPx() : 0;
        mouse.resize((int) canvas.getWidth(), (int) viewportHeight, (int) width, (int) height,
                cw > 0 ? cw : (int) width, ch > 0 ? ch : (int) height);
    }

    /** Lazily enable mouse encoding for hosts that forward pointer events. */
    public TerminalMouse mouse() {
        if (mouse == null) {
            mouse = new TerminalMouse(terminal, this::refresh);
            addEventFilter(ScrollEvent.SCROLL_STARTED, _ -> mouse.scrolling(true));
            addEventFilter(ScrollEvent.SCROLL_FINISHED, _ -> mouse.scrolling(false));
            mouse.origin(grid.getLayoutX(), grid.getLayoutY() - scrollOffset());
            resizeMouse();
            focusedProperty().addListener((_, _, focused) -> { if (!focused) mouse.reset(); });
            sceneProperty().addListener((_, _, scene) -> { if (scene == null) mouse.reset(); });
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
                viewportHeight = terminal.rows() * height;
                canvas.setHeight(viewportHeight);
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
        if (links != null) links.invalidate();
        var previous = colors;
        colors = state.colors();
        // OSC 10/11 can change the defaults without marking any rows dirty.
        if (previous == null || previous.foreground() != colors.foreground()
                || previous.background() != colors.background()) repaintAll = true;
        var next = state.cursor();
        boolean moved = !next.equals(position);
        position = next;
        if (fraction != 0 && (state.overscanBelow() == 0 || terminal.scrollback().scrollbar().offset() != fractionalRow)) {
            fraction = 0;
            state.setOverscanBelow(0);
        }
        viewportHeight = height * state.rows();
        double offset = Math.min(height - 1, Math.round(fraction * height));
        if (offset != scrollOffset()) {
            grid.setTranslateY(-offset);
            if (mouse != null) mouse.origin(grid.getLayoutX(), grid.getLayoutY() - offset);
            requestLayout();
        }
        double w = width * state.columns(), h = viewportHeight + (offset > 0 ? height : 0);
        if (canvas.getWidth() != w || canvas.getHeight() != h) {
            repaintAll = true;
            requestLayout();
            canvas.setWidth(w);
            canvas.setHeight(h);
        }
        if (mouse != null) resizeMouse();
        if (repaintAll) {
            repaintAll = false;
            blinkingRows.clear();
            state.forEachRow(row -> paint(row, colors));
        } else {
            state.forEachDirtyRow(row -> paint(row, colors));
        }
        if (offset > 0) paint(state.row(state.rows()), colors);
        paintImages(w, h);
        state.clean();
        if (moved && blink != null) {
            setBlinkOff(false);
            blink.playFromStart();
        }
        updateBlink();
    }

    private void paintImages(double w, double h) {
        long generation = state.imagePlacementsGeneration();
        if (generation == placementGeneration && (images == null ||
                (images.getWidth() == w && images.getHeight() == h))) return;
        placementGeneration = generation;
        var placements = KittyPlacements.overlay(state);
        if (placements.isEmpty()) {
            if (images != null) grid.getChildren().remove(images);
            images = null;
            previousTextures = Map.of();
            return;
        }
        if (images == null) {
            images = new Canvas();
            images.setMouseTransparent(true);
            grid.getChildren().add(1, images);
        }
        images.setWidth(w);
        images.setHeight(h);
        var g = images.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        // Grid coverage rounds up to whole cells. Draw the actual pixel rectangle in view units.
        int cw = state.cellWidthPx(), ch = state.cellHeightPx();
        double sx = cw == 0 ? 1 : width / cw;
        double sy = ch == 0 ? 1 : height / ch;
        // libghostty emits one virtual placement per row run. Upload each image once per paint.
        var textures = new HashMap<Integer, Texture>();
        for (var p : placements) {
            var texture = textureFor(p, textures);
            if (texture == null) continue;
            // Filtering a magnified strip can sample the adjacent placeholder row.
            g.setImageSmoothing(p.kittyKind() != ImagePlacement.KittyPlacementKind.VIRTUAL
                    || (p.pixelWidth() * sx <= p.sourceWidth() && p.pixelHeight() * sy <= p.sourceHeight()));
            g.drawImage(texture.image(), p.sourceX(), p.sourceY(), p.sourceWidth(), p.sourceHeight(),
                    p.viewportColumn() * width + p.cellOffsetX() * sx,
                    p.viewportRow() * height + p.cellOffsetY() * sy,
                    p.pixelWidth() * sx, p.pixelHeight() * sy);
        }
        previousTextures = retainTextures(textures);
    }

    private Texture textureFor(ImagePlacement p, Map<Integer, Texture> frame) {
        int id = p.imageId();
        var texture = frame.get(id);
        if (texture != null) return texture;
        var cached = cachedTexture(id);
        if (cached != null && cached.generation() == p.imageGeneration()) {
            frame.put(id, cached);
            return cached;
        }
        var storage = terminal.graphics();
        storage.withPixels(id, pixels -> {
            var image = storage.image(id).orElseThrow();
            if (image.generation() != p.imageGeneration()) return;
            var uploaded = upload(image, pixels);
            if (uploaded != null) frame.put(id, new Texture(image.generation(), uploaded));
        });
        return frame.get(id);
    }

    // Only the next redraw is budgeted: all strips must share their image within this frame.
    static Map<Integer, Texture> retainTextures(Map<Integer, Texture> textures) {
        var retained = new HashMap<Integer, Texture>();
        long remaining = MAX_TEXTURE_BYTES;
        for (var entry : textures.entrySet()) {
            if (retained.size() == MAX_TEXTURES) break;
            var image = entry.getValue().image();
            long bytes = 4L * (long) image.getWidth() * (long) image.getHeight();
            if (bytes > remaining) continue;
            remaining -= bytes;
            retained.put(entry.getKey(), entry.getValue());
        }
        return retained;
    }

    private static WritableImage upload(KittyImage image, java.lang.foreign.MemorySegment pixels) {
        int iw = image.width(), ih = image.height();
        var rgb = image.format() == KittyImage.PixelFormat.RGB;
        if (!rgb && image.format() != KittyImage.PixelFormat.RGBA) return null;
        var texture = new WritableImage(iw, ih);
        if (rgb) {
            texture.getPixelWriter().setPixels(0, 0, iw, ih, PixelFormat.getByteRgbInstance(),
                    pixels.asByteBuffer(), 3 * iw);
        } else {
            byte[] bgra = pixels.toArray(java.lang.foreign.ValueLayout.JAVA_BYTE);
            for (int i = 0; i < bgra.length; i += 4) {
                byte red = bgra[i];
                bgra[i] = bgra[i + 2];
                bgra[i + 2] = red;
            }
            texture.getPixelWriter().setPixels(0, 0, iw, ih, PixelFormat.getByteBgraInstance(),
                    bgra, 0, 4 * iw);
        }
        return texture;
    }

    /** Last presented cursor, including its position when hidden. Null before the first frame. */
    public Cursor cursor() { return position; }

    boolean blinking() { return blink != null; }

    private void updateBlink() {
        if (position == null || terminal.isClosed()) {
            stopBlink();
            return;
        }
        boolean active = isFocused() && isVisible() && getScene() != null;
        boolean needed = active && (!blinkingRows.isEmpty()
                || position.visible() && position.inViewport() && position.blinking());
        if (needed && blink == null) {
            blink = new Timeline(new KeyFrame(Duration.millis(500), _ -> {
                if (terminal.isClosed()) stopBlink();
                else setBlinkOff(!blinkOff);
            }));
            blink.setCycleCount(Timeline.INDEFINITE);
            blink.play();
        } else if (!needed && blink != null) {
            stopBlink();
            setBlinkOff(false);
        }
        paintCursor();
    }

    private void stopBlink() {
        if (blink != null) blink.stop();
        blink = null;
    }

    private void setBlinkOff(boolean off) {
        if (blinkOff == off) return;
        blinkOff = off;
        for (int i = blinkingRows.nextSetBit(0); i >= 0; i = blinkingRows.nextSetBit(i + 1))
            paint(state.row(i), colors);
        paintCursor();
    }

    private void paintCursor() {
        cursorGlyph.setVisible(false);
        cursor.setVisible(position.visible() && position.inViewport() && !(blinkOff && position.blinking()));
        if (!cursor.isVisible()) return;
        var style = getScene() != null && !isFocused() ? CursorStyle.BLOCK_HOLLOW : position.style();
        boolean hollow = style == CursorStyle.BLOCK_HOLLOW;
        var color = rgb(colors.cursor().orElse(colors.foreground()));
        int col = position.x() - (position.wideTail() ? 1 : 0);
        double x = col * width, y = position.y() * height;
        var cell = state.row(position.y()).cell(col);
        double span = cell.width() == CellWidth.WIDE ? width * 2 : width;
        cursor.setFill(hollow ? Color.TRANSPARENT : color);
        cursor.setStroke(hollow ? color : null);
        cursor.setWidth(style == CursorStyle.BAR ? Math.min(cursorWidth, width) : span);
        cursor.setHeight(style == CursorStyle.UNDERLINE ? Math.min(cursorWidth, height) : height);
        cursor.setX(x);
        cursor.setY(y + height - cursor.getHeight());
        if (style == CursorStyle.BLOCK && !cell.text().isEmpty() && cell.codePoint() != KITTY_PLACEHOLDER
                && !cell.style().invisible()
                && !(blinkOff && cell.style().blink() && cell.style().faint())) {
            cursorGlyph.setOpacity(blinkOff && cell.style().blink() ? 0.5 : 1);
            cursorGlyph.setText(cell.text());
            var face = fonts.forStyle(cell.style().flags());
            var mapped = mappedFont(cell.text(), face);
            cursorGlyph.setFont(mapped != null ? mapped : face);
            cursorGlyph.setFill(rgb(colors.background() == colors.cursor().orElse(colors.foreground())
                    ? colors.foreground() : colors.background()));
            cursorGlyph.setX(x);
            cursorGlyph.setY(y + textY);
            glyphClip.setX(x);
            glyphClip.setY(y);
            glyphClip.setWidth(span);
            glyphClip.setHeight(height);
            cursorGlyph.setVisible(true);
        }
    }

    private void paint(TerminalRow row, RenderColors colors) {
        var g = canvas.getGraphicsContext2D();
        int index = row.index();
        blinkingRows.clear(index);
        double y = index * height;
        // Tighter spacing or a shifted baseline must not leave ink in an adjacent dirty row.
        boolean clip = height < Math.round(fontHeight) || baselineOffset.get() != 0;
        if (clip) {
            g.save();
            g.beginPath();
            g.rect(0, y, canvas.getWidth(), height);
            g.clip();
        }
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
                fg = selectionForeground < 0 ? colors.background() : selectionForeground;
                bg = selectionBackground < 0 ? colors.foreground() : selectionBackground;
            }
            if (bg != colors.background()) {
                g.setFill(rgb(bg));
                g.fillRect(x, y, size, height);
            }
            if ((flags & CellStyle.INVISIBLE) != 0) return;
            boolean blinking = (flags & CellStyle.BLINK) != 0;
            if (blinking) blinkingRows.set(index);
            if (blinking && blinkOff) {
                if ((flags & CellStyle.FAINT) != 0) return;
                g.setGlobalAlpha(0.5);
            }
            if ((flags & CellStyle.FAINT) != 0) fg = (fg & bg) + (((fg ^ bg) & 0xfefefe) >> 1);
            if (cell.hasText()) {
                var text = cell.text();
                // Space still owns its background, selection and decorations, but has no ink.
                if (!text.equals(" ") && text.codePointAt(0) != KITTY_PLACEHOLDER) {
                    g.setFill(rgb(fg));
                    var face = fonts.forStyle(flags);
                    var mapped = mappedFont(text, face);
                    if (mapped != null) {
                        g.save();
                        g.beginPath();
                        g.rect(x, y, size, height);
                        g.clip();
                        g.setFont(mapped);
                        g.fillText(text, x, y + textY, size);
                        g.restore();
                    } else if (!drawSpecial(text, x, y, size)) {
                        g.setFont(face);
                        g.fillText(text, x, y + textY, size);
                    }
                }
            }
            if ((flags & (CellStyle.STRIKETHROUGH | CellStyle.OVERLINE)) != 0) {
                g.setFill(rgb(fg));
                if ((flags & CellStyle.STRIKETHROUGH) != 0) g.fillRect(x, y + Math.min(Math.floor(height / 2), height - lineWidth), size, lineWidth);
                if ((flags & CellStyle.OVERLINE) != 0) g.fillRect(x, y, size, lineWidth);
            }
            var underline = CellStyle.underline(flags);
            if (underline != Underline.NONE)
                paintUnderline(underline, cell.style().underlineColor(), fg, x, y, size);
            if (blinking && blinkOff) g.setGlobalAlpha(1);
        });
        if (clip) g.restore();
    }

    private void paintUnderline(Underline underline, TerminalColor ink, int fg, double x, double y, double size) {
        var g = canvas.getGraphicsContext2D();
        int color = switch (ink) {
            case TerminalColor.Default ignored -> fg;
            case TerminalColor.Palette p -> colors.paletteColor(p.index());
            case TerminalColor.Rgb c -> c.packed();
        };
        g.setFill(rgb(color));
        double base = y + underlineY;
        switch (underline) {
            case SINGLE -> g.fillRect(x, base, size, lineWidth);
            case DOUBLE -> {
                g.fillRect(x, base, size, lineWidth);
                if (underlineY >= lineWidth + 1) g.fillRect(x, base - lineWidth - 1, size, lineWidth);
            }
            case DOTTED, DASHED -> {
                int length = underline == Underline.DOTTED ? 1 : 4;
                for (double i = 0; i < size; i += length + 2)
                    g.fillRect(x + i, base, Math.min(length, size - i), lineWidth);
            }
            case CURLY -> {
                for (int i = 0; i < size; i++)
                    g.fillRect(x + i, Math.clamp(base + 1 - Math.abs((int)(x + i) % 4 - 2),
                            y, y + height - lineWidth), 1, lineWidth);
            }
            case NONE -> {}
        }
    }

    private boolean drawSpecial(String text, double x, double y, double size) {
        if (text.length() == 1) return text.charAt(0) >= '─'
                && CellGraphics.draw(canvas.getGraphicsContext2D(), text.charAt(0), x, y, size, height, ruleWidth);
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
        stopBlink();
        position = null;
        setMouseTarget(null);
        if (links != null) links.close();
        pasteTarget = null;
        pasteHandler = null;
        emoji = null;
        glyphFontResolver = null;
        state.close();
        canvas.setWidth(0);
        canvas.setHeight(0);
        viewportHeight = 0;
        images = null;
        previousTextures = Map.of();
        onTerminalResize = null;
        grid.getChildren().clear();
        getChildren().clear();
    }
}
