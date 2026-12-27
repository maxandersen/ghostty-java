package dk.xam.ghostty.swing;

import dk.xam.ghostty.terminal.TerminalFontFamilies;
import dk.xam.ghostty.terminal.LinkIndex;
import dk.xam.ghostty.terminal.TerminalLink;
import dk.xam.ghostty.terminal.TerminalSize;
import dk.xam.ghostty.vt.Cursor;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.PtyWriter;
import dk.xam.ghostty.vt.RenderState;
import dk.xam.ghostty.vt.TerminalInput;
import dk.xam.ghostty.vt.TerminalInput.Key;

import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static java.awt.event.KeyEvent.*;

/** EDT-owned view. The host writes output to the terminal, then calls repaint() from any thread. */
public final class TerminalView extends JComponent implements AutoCloseable {
    private final GhosttyTerminal terminal;
    private final RenderState state;
    private final TerminalRenderer renderer;
    private final PtyWriter send;
    private final Consumer<TerminalSize> resize;
    private final TerminalMouse mouse;
    private final Supplier<Clipboard> clipboard;
    private Predicate<String> confirmUnsafe = this::confirmPaste;
    private TerminalSize fitted;
    private char highSurrogate;
    private Cursor lastCursor;
    private boolean blinkOff, painted;
    private LinkIndex links;
    private boolean revealLinks;
    private final Timer retryFrame = new Timer(1000, e -> repaint());
    private final Timer blink = new Timer(500, e -> {
        blinkOff = !blinkOff;
        repaint();
    });

    /** Passive view: keep the session's grid and cell pixels, even on a different display. */
    public TerminalView(GhosttyTerminal terminal, PtyWriter send) {
        this(terminal, send, null);
    }

    /** Callbacks receive input and the fitted grid with physical cell pixels on the EDT. */
    public TerminalView(GhosttyTerminal terminal, PtyWriter send, Consumer<TerminalSize> resize) {
        this(terminal, send, resize, defaultFont());
    }

    static Font defaultFont() {
        var installed = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
        return new Font(TerminalFontFamilies.preferred(List.of(installed)), Font.PLAIN, 16);
    }

    /** The supplied regular face determines the grid and mouse geometry for this view. */
    public TerminalView(GhosttyTerminal terminal, PtyWriter send, Consumer<TerminalSize> resize, Font font) {
        this(terminal, send, resize, font, () -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard());
    }

    TerminalView(GhosttyTerminal terminal, PtyWriter send, Consumer<TerminalSize> resize,
                 Font font, Supplier<Clipboard> clipboard) {
        retryFrame.setRepeats(false);
        this.clipboard = clipboard;
        this.terminal = terminal;
        this.send = send;
        this.resize = resize;
        setFont(java.util.Objects.requireNonNull(font));
        state = terminal.createRenderState();
        renderer = new TerminalRenderer(state, getFontMetrics(getFont()));
        setPreferredSize(new Dimension(terminal.columns() * renderer.width, terminal.rows() * renderer.height));
        setFocusable(true);
        setFocusTraversalKeysEnabled(false);
        setOpaque(true);
        setBackground(Color.BLACK);
        mouse = new TerminalMouse(this, terminal, send, renderer.width, renderer.height);
        addPropertyChangeListener("graphicsConfiguration", _ -> revalidate());
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent e) { repaint(); }
            @Override public void focusLost(FocusEvent e) {
                mouse.reset();
                stopBlink();
                repaint();
            }
        });
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) {
                stopBlink();
                mouse.reset();
                renderer.invalidate();
            }
        });
    }

    @Override public void doLayout() {
        var config = getGraphicsConfiguration();
        var scale = config == null ? null : config.getDefaultTransform();
        fit(scale == null ? 1 : scale.getScaleX(), scale == null ? 1 : scale.getScaleY());
    }

    void fit(double scaleX, double scaleY) {
        if (resize == null || state.isClosed() || getWidth() == 0 || getHeight() == 0) return;
        var size = TerminalSize.scaled(Math.clamp(getWidth() / renderer.width, 1, 65535),
                Math.clamp(getHeight() / renderer.height, 1, 65535), renderer.width, renderer.height, scaleX, scaleY);
        if (size.equals(fitted)) return;
        size.applyTo(terminal);
        fitted = size;
        painted = false;
        mouse.resize(size);
        resize.accept(size);
        repaint();
    }

    @Override protected void paintComponent(Graphics g) {
        g.setColor(getBackground());
        g.fillRect(0, 0, getWidth(), getHeight());
        if (state.isClosed()) return;
        if (!renderer.paint((Graphics2D) g, blinkOff ? lastCursor : null)) {
            retryFrame.start(); // Retry a stalled DEC 2026 frame even if the PTY goes silent.
            return;
        }
        retryFrame.stop();
        if (resize == null && state.cellWidthPx() > 0 && state.cellHeightPx() > 0) {
            var size = new TerminalSize(state.columns(), state.rows(), state.cellWidthPx(), state.cellHeightPx());
            if (!size.equals(fitted)) {
                fitted = size;
                mouse.resize(size);
            }
        }
        painted = true;
        if (links != null) {
            links.invalidate();
            if (revealLinks) paintLinks(g);
        }
        var cursor = state.cursor();
        if (!isShowing() || !isFocusOwner() || !cursor.visible() || !cursor.inViewport() || !cursor.blinking()) {
            stopBlink();
        } else if (!cursor.equals(lastCursor)) {
            lastCursor = cursor;
            blinkOff = false;
            blink.restart();
        }
    }

    /** Receive untrusted OSC 8 metadata on a local single left click. Null disables activation. */
    public void setOnLink(Consumer<TerminalLink> action) {
        links().setOnLink(action);
    }

    /** Register matchers on the EDT. Hit coordinates are terminal cells. */
    public LinkIndex links() {
        if (links == null) links = new LinkIndex(state);
        return links;
    }

    /** Underline visible matches until disabled. No key binding is installed. */
    public void setRevealLinks(boolean reveal) {
        if (revealLinks == reveal) return;
        revealLinks = reveal;
        repaint();
    }

    private void paintLinks(Graphics g) {
        g.setColor(new java.awt.Color(0x00bfff));
        for (var hit : links.visible()) {
            for (int row = hit.startRow(); row <= hit.endRow(); row++) {
                int left = hit.firstColumn(row);
                g.fillRect(left * renderer.width, (row + 1) * renderer.height - 1,
                        (hit.lastColumn(row) - left + 1) * renderer.width, 1);
            }
        }
    }

    LinkIndex.Press linkAt(int column, int row, int modifiers) {
        return painted && links != null ? links.press(column, row, modifiers) : null;
    }

    private void stopBlink() {
        blink.stop();
        lastCursor = null;
        blinkOff = false;
    }

    @Override protected void processKeyEvent(KeyEvent e) {
        if (state.isClosed() || e.isConsumed()) return;
        if (e.getID() == KEY_PRESSED && shortcut(e)) {
            e.consume();
            return;
        }
        if (e.isMetaDown()) return;
        var key = translate(e);
        if (key == null) return;
        e.consume();
        sendInput(terminal.input().encodeKey(key));
    }

    private boolean shortcut(KeyEvent e) {
        int mods = e.getModifiersEx();
        int code = e.getKeyCode();
        if (mods == META_DOWN_MASK || mods == (CTRL_DOWN_MASK | SHIFT_DOWN_MASK)) {
            if (code == VK_C) copySelection();
            else if (code == VK_V) pasteClipboard();
            else return false;
            return true;
        }
        if (mods != SHIFT_DOWN_MASK) return false;
        var history = terminal.scrollback();
        switch (code) {
            case VK_PAGE_UP -> history.scrollBy(-terminal.rows());
            case VK_PAGE_DOWN -> history.scrollBy(terminal.rows());
            case VK_HOME -> history.scrollToTop();
            case VK_END -> history.scrollToBottom();
            default -> { return false; }
        }
        repaint();
        return true;
    }

    private void sendInput(byte[] bytes) {
        if (bytes.length == 0) return;
        if (!terminal.scrollback().viewportAtBottom()) {
            terminal.scrollback().scrollToBottom();
            repaint();
        }
        send.write(bytes);
    }

    /** Explicit user action only; terminal output never reads or writes the clipboard. */
    public void copySelection() {
        if (state.isClosed()) return;
        String text = terminal.selection().text();
        if (text.isEmpty()) return;
        try {
            clipboard.get().setContents(new StringSelection(text), null);
        } catch (IllegalStateException | java.awt.HeadlessException | SecurityException unavailable) {
            getToolkit().beep();
        }
    }

    public void pasteClipboard() {
        if (state.isClosed()) return;
        String text;
        try {
            text = (String) clipboard.get().getData(DataFlavor.stringFlavor);
        } catch (IOException | UnsupportedFlavorException | IllegalStateException
                 | java.awt.HeadlessException | SecurityException unavailable) {
            getToolkit().beep();
            return;
        }
        pasteText(text);
    }

    /** Override the default Cancel-first dialog, e.g. to deny unsafe pastes outright. */
    public void setConfirmUnsafePaste(Predicate<String> confirm) {
        confirmUnsafe = java.util.Objects.requireNonNull(confirm);
    }

    private boolean confirmPaste(String text) {
        if (GraphicsEnvironment.isHeadless()) return false;
        String[] options = {"Cancel", "Paste"};
        return JOptionPane.showOptionDialog(this,
                "This paste contains control characters or line breaks and may run commands. Paste anyway?",
                "Confirm paste", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[0]) == 1;
    }

    public void pasteText(String text) {
        if (state.isClosed() || text == null) return;
        // A modal confirmation runs a nested event loop that may close the view.
        sendInput(terminal.input().encodePaste(text, value -> confirmUnsafe.test(value) && !state.isClosed()));
    }

    private TerminalInput.KeyEvent translate(KeyEvent e) {
        boolean ctrl = e.isControlDown() && !e.isAltDown();
        if (e.getID() == KEY_TYPED && !ctrl) {
            char ch = e.getKeyChar();
            if (Character.isISOControl(ch)) return null; // already handled on press
            if (Character.isHighSurrogate(ch)) {
                highSurrogate = ch;
                return null;
            }
            String text = Character.isLowSurrogate(ch) && highSurrogate != 0
                    ? new String(new char[]{highSurrogate, ch}) : String.valueOf(ch);
            highSurrogate = 0;
            return TerminalInput.KeyEvent.press(TerminalInput.printable(0, 0).key(), 0, text, 0);
        }
        if (e.getID() != KEY_PRESSED) return null;
        int mods = (e.isShiftDown() ? TerminalInput.SHIFT : 0) | (ctrl ? TerminalInput.CTRL : 0)
                | (e.isAltDown() ? TerminalInput.ALT : 0);
        int code = e.getKeyCode();
        if (ctrl && code >= VK_A && code <= VK_Z) return TerminalInput.letter((char) ('a' + code - VK_A), mods);
        if (code >= VK_F1 && code <= VK_F12) return Key.valueOf("F" + (code - VK_F1 + 1)).press(mods);
        Key key = switch (code) {
            case VK_ENTER -> Key.ENTER;
            case VK_BACK_SPACE -> Key.BACKSPACE;
            case VK_ESCAPE -> Key.ESCAPE;
            case VK_TAB -> Key.TAB;
            case VK_UP -> Key.ARROW_UP;
            case VK_DOWN -> Key.ARROW_DOWN;
            case VK_LEFT -> Key.ARROW_LEFT;
            case VK_RIGHT -> Key.ARROW_RIGHT;
            case VK_HOME -> Key.HOME;
            case VK_END -> Key.END;
            case VK_INSERT -> Key.INSERT;
            case VK_DELETE -> Key.DELETE;
            case VK_PAGE_UP -> Key.PAGE_UP;
            case VK_PAGE_DOWN -> Key.PAGE_DOWN;
            default -> null;
        };
        return key == null ? null : key.press(mods);
    }

    /** Releases only this view's resources, never the caller's terminal. */
    @Override public void close() {
        stopBlink();
        retryFrame.stop();
        if (links != null) links.close();
        mouse.close();
        renderer.invalidate();
        state.close();
    }
}
