package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.terminal.SelectionGesture;
import dk.xam.ghostty.terminal.WheelTarget;
import dk.xam.ghostty.vt.TerminalInput;
import dk.xam.ghostty.vt.TerminalInput.MouseAction;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.util.Duration;

import java.util.Arrays;
import java.util.EnumSet;

/**
 * One per view. Pass view-local coordinates. Null leaves the event to the host;
 * an empty array means handled locally. The caller consumes handled events.
 */
public final class TerminalMouse {
    private static final byte[] LOCAL = new byte[0];
    private final GhosttyTerminal terminal;
    private final Runnable refresh;
    private Timeline autoscroll;
    private final SelectionGesture selection;
    private final EnumSet<MouseButton> pressed = EnumSet.noneOf(MouseButton.class);
    private int width, height, cellWidth, cellHeight, reportWidth, reportHeight;
    private double left, top;

    void origin(double left, double top) {
        this.left = left;
        this.top = top;
    }
    private byte[] lastMotion;
    private double remainder;
    private boolean scrolling;
    private WheelTarget wheelTarget;
    private java.util.function.DoubleConsumer smoothScroll;
    private Glide glide;

    void smoothScroll(java.util.function.DoubleConsumer scroll) {
        if (glide != null) glide.stop();
        smoothScroll = scroll;
        remainder = 0;
    }

    /** Only wheel notches need interpolation. Trackpads already supply their own inertia. */
    private final class Glide extends javafx.animation.AnimationTimer {
        private double remaining;
        private long last;

        void add(double rows) {
            if (Math.signum(remaining) != Math.signum(rows)) remaining = 0;
            remaining += rows;
            start();
        }

        @Override public void handle(long now) {
            if (terminal.isClosed() || WheelTarget.resolve(terminal, false) != WheelTarget.HISTORY) {
                stop();
                return;
            }
            double elapsed = last == 0 ? 16_000_000 : now - last;
            last = now;
            double step = Math.abs(remaining) < 0.02 ? remaining
                    : remaining * (1 - Math.exp(-elapsed / 35_000_000));
            remaining -= step;
            smoothScroll.accept(step);
            if (remaining == 0) stop();
        }

        @Override public void stop() {
            super.stop();
            last = 0;
            remaining = 0;
        }
    }

    void scrolling(boolean active) {
        scrolling = active;
        if (active) remainder = 0;
    }

    TerminalMouse(GhosttyTerminal terminal, Runnable refresh) {
        this.terminal = terminal;
        selection = new SelectionGesture(terminal);
        this.refresh = refresh;
    }

    void resize(int width, int height, int cellWidth, int cellHeight) {
        resize(width, height, cellWidth, cellHeight, cellWidth, cellHeight);
    }

    void resize(int width, int height, int cellWidth, int cellHeight, int reportWidth, int reportHeight) {
        if (this.width == width && this.height == height && this.cellWidth == cellWidth
                && this.cellHeight == cellHeight && this.reportWidth == reportWidth && this.reportHeight == reportHeight)
            return;
        stopScrolling();
        terminal.input().setMouseGeometry(width / cellWidth * reportWidth, height / cellHeight * reportHeight,
                reportWidth, reportHeight);
        this.reportWidth = reportWidth;
        this.reportHeight = reportHeight;
        this.width = width;
        this.height = height;
        this.cellWidth = cellWidth;
        this.cellHeight = cellHeight;
        lastMotion = null;
        remainder = 0;
    }

    /** Forget unfinished gestures on focus loss. */
    public void reset() {
        stopScrolling();
        scrolling = false;
        pressed.clear();
        selection.reset();
        lastMotion = null;
        remainder = 0;
    }

    private void stopScrolling() {
        if (glide != null) glide.stop();
        if (autoscroll != null) autoscroll.stop();
    }

    private void scrollSelection() {
        if (selection.scroll()) refresh.run();
        else stopScrolling();
    }

    /**
     * Optional local selection handler. Call only when encode returned null.
     * Refresh the view after a handled event. The host decides whether to copy on release.
     */
    public boolean select(MouseEvent event) {
        return select(event, SelectionGesture.Shape.LINEAR);
    }

    /** The press chooses the shape for the entire drag, including autoscroll. */
    public boolean select(MouseEvent event, SelectionGesture.Shape shape) {
        if (event.isConsumed()) return false;
        var type = event.getEventType();
        if (event.getButton() != MouseButton.PRIMARY
                && !(type == MouseEvent.MOUSE_DRAGGED && event.isPrimaryButtonDown())) return false;
        double x = event.getX() - left, y = event.getY() - top;
        if (type == MouseEvent.MOUSE_PRESSED) {
            stopScrolling();
            selection.press(Math.clamp((int) x, 0, width - 1) / cellWidth,
                    Math.clamp((int) y, 0, height - 1) / cellHeight, event.getClickCount(), shape);
        } else if (selection.active() && type == MouseEvent.MOUSE_DRAGGED) {
            if (!selection.drag((int) Math.floor(x / cellWidth), (int) Math.floor(y / cellHeight))) {
                stopScrolling();
            } else {
                // Drag events stop when the pointer rests outside the viewport.
                if (autoscroll == null) {
                    autoscroll = new Timeline(new KeyFrame(Duration.millis(60), _ -> scrollSelection()));
                    autoscroll.setCycleCount(Timeline.INDEFINITE);
                }
                autoscroll.play();
            }
        } else if (selection.active() && type == MouseEvent.MOUSE_RELEASED) {
            stopScrolling();
            selection.release();
        } else return false;
        return true;
    }

    /** The host can reserve a press for selection. Its drag and release stay local. */
    public byte[] encode(MouseEvent event, boolean select) {
        if (event.isConsumed()) return null;
        var type = event.getEventType();
        var button = event.getButton();
        MouseAction action;
        if (type == MouseEvent.MOUSE_PRESSED) {
            pressed.remove(button);
            if (select || !terminal.mouseTracking()) return null;
            action = MouseAction.PRESS;
        } else if (type == MouseEvent.MOUSE_RELEASED) {
            if (!pressed.remove(button)) return null;
            action = MouseAction.RELEASE;
        } else if (type == MouseEvent.MOUSE_DRAGGED) {
            if (button == MouseButton.NONE) {
                if (event.isPrimaryButtonDown()) button = MouseButton.PRIMARY;
                else if (event.isSecondaryButtonDown()) button = MouseButton.SECONDARY;
                else if (event.isMiddleButtonDown()) button = MouseButton.MIDDLE;
            }
            if (!pressed.contains(button)) return null;
            action = MouseAction.MOTION;
        } else if (type == MouseEvent.MOUSE_MOVED) {
            if (select || !terminal.mouseTracking()) return null;
            action = MouseAction.MOTION;
            button = MouseButton.NONE;
        } else return null;

        int id = switch (button) {
            case PRIMARY -> 1;
            case SECONDARY -> 2;
            case MIDDLE -> 3;
            default -> 0;
        };
        if (id == 0 && type != MouseEvent.MOUSE_MOVED) return null;
        int mods = modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        var bytes = encode(action, id, mods, event.getX() - left, event.getY() - top);
        if (action == MouseAction.PRESS && bytes.length != 0) pressed.add(button);
        // Compare reports, not cells: SGR pixel tracking must retain sub-cell moves.
        if (action == MouseAction.MOTION && Arrays.equals(lastMotion, bytes)) return LOCAL;
        lastMotion = action == MouseAction.MOTION ? bytes.clone() : null;
        return bytes;
    }

    private boolean discrete(ScrollEvent event) {
        if (scrolling || event.isInertia() || event.getTouchCount() != 0) return false;
        if (event.getTextDeltaYUnits() != ScrollEvent.VerticalTextScrollUnits.NONE)
            return Math.abs(event.getTextDeltaY()) >= 1;
        double total = event.getTotalDeltaY();
        return total == 0 || Math.abs(total - event.getDeltaY()) < 1e-6;
    }

    private double rows(ScrollEvent event, boolean discrete) {
        double text = event.getTextDeltaY();
        if (text != 0) {
            if (event.getTextDeltaYUnits() == ScrollEvent.VerticalTextScrollUnits.LINES) return text;
            if (event.getTextDeltaYUnits() == ScrollEvent.VerticalTextScrollUnits.PAGES) return text * (height / cellHeight);
        }
        double delta = event.getDeltaY();
        if (discrete && event.getMultiplierY() > 0) {
            remainder = 0; // A previous trackpad gesture must not cancel a wheel tick.
            double ticks = delta / event.getMultiplierY();
            return Math.copySign(Math.max(1, Math.abs(ticks)), ticks);
        }
        return delta / cellHeight;
    }

    /** Scroll history, report wheel buttons or encode alternate-screen cursor keys. */
    public byte[] encode(ScrollEvent event, boolean forceHistory) {
        if (event.isConsumed() || event.getEventType() != ScrollEvent.SCROLL || event.getDeltaY() == 0)
            return null;
        var target = WheelTarget.resolve(terminal, forceHistory);
        if (target != wheelTarget) remainder = 0;
        wheelTarget = target;
        boolean discrete = discrete(event);
        double lines = rows(event, discrete);
        if (!Double.isFinite(lines)) return null;
        if (smoothScroll != null && target == WheelTarget.HISTORY) {
            if (discrete && !forceHistory) {
                if (glide == null) glide = new Glide();
                glide.add(-lines);
            } else {
                if (glide != null) glide.stop();
                smoothScroll.accept(-lines);
            }
            return LOCAL;
        }
        if (glide != null) glide.stop();
        remainder += lines;
        int rows = (int) remainder;
        remainder %= 1;
        if (rows == 0) return LOCAL;
        if (target == WheelTarget.HISTORY) {
            terminal.scrollback().scrollBy(-(long) rows);
            return LOCAL;
        }
        int mods = modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        var tick = target == WheelTarget.CURSOR_KEYS
                ? terminal.input().encodeKey((rows > 0 ? TerminalInput.Key.ARROW_UP : TerminalInput.Key.ARROW_DOWN).press(mods))
                : encode(MouseAction.PRESS, rows > 0 ? 4 : 5, mods, event.getX() - left, event.getY() - top);
        lastMotion = null;
        // Bound each synthesized wheel burst, including accelerated trackpad deltas.
        int count = (int) Math.min(256, Math.abs((long) rows));
        if (tick.length == 0 || count == 1) return tick;
        var bytes = new byte[tick.length * count];
        for (int i = 0; i < bytes.length; i += tick.length)
            System.arraycopy(tick, 0, bytes, i, tick.length);
        return bytes;
    }

    private byte[] encode(MouseAction action, int button, int mods, double x, double y) {
        return terminal.input().encodeMouse(new TerminalInput.MouseEvent(action, button, mods,
                (float) Math.clamp(x * reportWidth / cellWidth, 0, width / cellWidth * reportWidth - 1),
                (float) Math.clamp(y * reportHeight / cellHeight, 0, height / cellHeight * reportHeight - 1)));
    }

    private static int modifiers(boolean shift, boolean ctrl, boolean alt, boolean meta) {
        return (shift ? TerminalInput.SHIFT : 0) | (ctrl ? TerminalInput.CTRL : 0)
                | (alt ? TerminalInput.ALT : 0) | (meta ? TerminalInput.SUPER : 0);
    }
}
