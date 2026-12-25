package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.Selection;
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
    private int direction, dragColumn;
    private final EnumSet<MouseButton> pressed = EnumSet.noneOf(MouseButton.class);
    private int width, height, cellWidth, cellHeight, reportWidth, reportHeight;
    private double left, top;

    void origin(double left, double top) {
        this.left = left;
        this.top = top;
    }
    private boolean selecting, clearOnRelease;
    private byte[] lastMotion;
    private double remainder;
    private boolean reporting;

    TerminalMouse(GhosttyTerminal terminal, Runnable refresh) {
        this.terminal = terminal;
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
        pressed.clear();
        selecting = false;
        lastMotion = null;
        remainder = 0;
    }

    private void stopScrolling() {
        if (autoscroll != null) autoscroll.stop();
    }

    private void scrollSelection() {
        if (terminal.isClosed()) {
            stopScrolling();
            return;
        }
        var history = terminal.scrollback();
        var bar = history.scrollbar();
        if (direction < 0 ? bar.offset() == 0 : bar.atBottom()) {
            stopScrolling();
            return;
        }
        history.scrollBy(direction);
        int row = direction < 0 ? 0 : height / cellHeight - 1;
        if (!terminal.selection().extendTo(dragColumn, row)) stopScrolling();
        refresh.run();
    }

    /**
     * Optional local selection handler. Call only when encode returned null.
     * Refresh the view after a handled event. The host decides whether to copy on release.
     */
    public boolean select(MouseEvent event) {
        if (event.isConsumed()) return false;
        var type = event.getEventType();
        if (event.getButton() != MouseButton.PRIMARY
                && !(type == MouseEvent.MOUSE_DRAGGED && event.isPrimaryButtonDown())) return false;
        var selection = terminal.selection();
        int column = Math.clamp((int) (event.getX() - left), 0, width - 1) / cellWidth;
        int row = Math.clamp((int) (event.getY() - top), 0, height - 1) / cellHeight;
        if (type == MouseEvent.MOUSE_PRESSED) {
            stopScrolling();
            var unit = switch (event.getClickCount()) {
                case 2 -> Selection.Unit.WORD;
                case 3 -> Selection.Unit.LINE;
                default -> Selection.Unit.CELL;
            };
            selection.start(column, row, unit);
            selecting = true;
            clearOnRelease = unit == Selection.Unit.CELL;
        } else if (selecting && type == MouseEvent.MOUSE_DRAGGED) {
            clearOnRelease = false;
            direction = event.getY() < top ? -1 : event.getY() - top >= height ? 1 : 0;
            if (!selection.extendTo(column, row) || direction == 0) {
                stopScrolling();
            } else {
                dragColumn = column;
                // Drag events stop when the pointer rests outside the viewport.
                if (autoscroll == null) {
                    autoscroll = new Timeline(new KeyFrame(Duration.millis(60), _ -> scrollSelection()));
                    autoscroll.setCycleCount(Timeline.INDEFINITE);
                }
                autoscroll.play();
            }
        } else if (selecting && type == MouseEvent.MOUSE_RELEASED) {
            stopScrolling();
            selecting = false;
            if (clearOnRelease) selection.clear();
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

    /** Scroll history unless the application requested tracking and the host allows it. */
    public byte[] encode(ScrollEvent event, boolean forceHistory) {
        if (event.isConsumed() || event.getEventType() != ScrollEvent.SCROLL || event.getDeltaY() == 0)
            return null;
        boolean report = !forceHistory && terminal.mouseTracking();
        if (report != reporting) remainder = 0;
        reporting = report;
        double lines = event.getTextDeltaYUnits() == ScrollEvent.VerticalTextScrollUnits.LINES
                ? event.getTextDeltaY() : event.getDeltaY() / cellHeight;
        if (!Double.isFinite(lines)) return null;
        remainder += lines;
        int rows = (int) remainder;
        remainder %= 1;
        if (rows == 0) return LOCAL;
        if (!report) {
            terminal.scrollback().scrollBy(-(long) rows);
            return LOCAL;
        }
        int mods = modifiers(event.isShiftDown(), event.isControlDown(), event.isAltDown(), event.isMetaDown());
        var tick = encode(MouseAction.PRESS, rows > 0 ? 4 : 5, mods, event.getX() - left, event.getY() - top);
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
