package dk.xam.ghostty.swing;

import dk.xam.ghostty.terminal.TerminalLink;
import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.PtyWriter;
import dk.xam.ghostty.vt.Selection;
import dk.xam.ghostty.vt.TerminalInput;
import dk.xam.ghostty.vt.TerminalInput.MouseAction;

import javax.swing.Timer;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.Arrays;

import static java.awt.event.MouseEvent.*;

final class TerminalMouse extends MouseAdapter {
    private final TerminalView view;
    private final GhosttyTerminal terminal;
    private final PtyWriter send;
    private final int cellWidth, cellHeight;
    private int width, height;
    private int pressed;
    private TerminalLink pressedLink;
    private byte[] lastMotion;
    private double remainder;
    private boolean reporting, selecting, clearOnRelease;
    private int direction, dragColumn;
    private final Timer autoscroll = new Timer(60, _ -> scrollSelection());

    TerminalMouse(TerminalView view, GhosttyTerminal terminal, PtyWriter send, int cellWidth, int cellHeight) {
        this.view = view;
        this.terminal = terminal;
        this.send = send;
        this.cellWidth = cellWidth;
        this.cellHeight = cellHeight;
    }

    void resize(int columns, int rows) {
        autoscroll.stop();
        pressedLink = null;
        width = columns * cellWidth;
        height = rows * cellHeight;
        terminal.input().setMouseGeometry(width, height, cellWidth, cellHeight);
        lastMotion = null;
        remainder = 0;
    }

    void reset() {
        autoscroll.stop();
        selecting = false;
        pressedLink = null;
        pressed = 0;
        lastMotion = null;
        remainder = 0;
    }

    void close() {
        reset();
        width = 0;
    }

    private boolean ignore(MouseEvent e) {
        return width == 0 || e.isConsumed() || terminal.isClosed();
    }

    private int x(MouseEvent e) { return Math.clamp(e.getX(), 0, width - 1); }
    private int y(MouseEvent e) { return Math.clamp(e.getY(), 0, height - 1); }

    @Override public void mousePressed(MouseEvent e) {
        if (ignore(e)) return;
        view.requestFocusInWindow();
        int button = e.getButton();
        if (button < BUTTON1 || button > BUTTON3) return;
        pressed &= ~getMaskForButton(button);
        if (!e.isShiftDown() && terminal.mouseTracking()) {
            if (report(e, MouseAction.PRESS, button, 1)) pressed |= getMaskForButton(button);
        } else if (button == BUTTON1) {
            autoscroll.stop();
            var unit = switch (e.getClickCount()) {
                case 2 -> Selection.Unit.WORD;
                case 3 -> Selection.Unit.LINE;
                default -> Selection.Unit.CELL;
            };
            pressedLink = e.getClickCount() == 1 && inside(e)
                    ? view.linkAt(e.getX() / cellWidth, e.getY() / cellHeight, modifiers(e)) : null;
            terminal.selection().start(x(e) / cellWidth, y(e) / cellHeight, unit);
            selecting = true;
            clearOnRelease = unit == Selection.Unit.CELL;
            e.consume();
            view.repaint();
        }
    }

    // Only the original press decides whether a gesture belongs to the application.
    @Override public void mouseDragged(MouseEvent e) {
        if (ignore(e)) return;
        if (selecting && (e.getModifiersEx() & BUTTON1_DOWN_MASK) != 0) {
            pressedLink = null;
            clearOnRelease = false;
            dragColumn = x(e) / cellWidth;
            direction = e.getY() < 0 ? -1 : e.getY() >= height ? 1 : 0;
            if (terminal.selection().extendTo(dragColumn, y(e) / cellHeight) && direction != 0)
                autoscroll.start();
            else autoscroll.stop();
            e.consume();
            view.repaint();
            return;
        }
        for (int button = BUTTON1; button <= BUTTON3; button++) {
            if ((pressed & e.getModifiersEx() & getMaskForButton(button)) != 0) {
                report(e, MouseAction.MOTION, button, 1);
                return;
            }
        }
    }

    private void scrollSelection() {
        if (terminal.isClosed()) {
            autoscroll.stop();
            return;
        }
        var history = terminal.scrollback();
        var bar = history.scrollbar();
        if (direction < 0 ? bar.offset() == 0 : bar.atBottom()) {
            autoscroll.stop();
            return;
        }
        history.scrollBy(direction);
        if (!terminal.selection().extendTo(dragColumn, direction < 0 ? 0 : height / cellHeight - 1))
            autoscroll.stop();
        view.repaint();
    }

    @Override public void mouseReleased(MouseEvent e) {
        if (ignore(e)) return;
        int button = e.getButton();
        if (button < BUTTON1 || button > BUTTON3) return;
        int mask = getMaskForButton(button);
        if ((pressed & mask) != 0) {
            pressed &= ~mask;
            report(e, MouseAction.RELEASE, button, 1);
        } else if (button == BUTTON1 && selecting) {
            autoscroll.stop();
            selecting = false;
            if (clearOnRelease) terminal.selection().clear();
            e.consume();
            view.repaint();
            var link = pressedLink;
            pressedLink = null;
            if (link != null && inside(e) && e.getX() / cellWidth == link.column()
                    && e.getY() / cellHeight == link.row()) view.activate(link);
        }
    }

    private boolean inside(MouseEvent e) {
        return e.getX() == x(e) && e.getY() == y(e);
    }

    @Override public void mouseMoved(MouseEvent e) {
        if (!ignore(e) && !e.isShiftDown() && terminal.mouseTracking())
            report(e, MouseAction.MOTION, NOBUTTON, 1);
    }

    @Override public void mouseWheelMoved(MouseWheelEvent e) {
        if (ignore(e)) return;
        boolean track = !e.isShiftDown() && terminal.mouseTracking();
        if (track != reporting) remainder = 0;
        reporting = track;
        int amount = e.getScrollType() == MouseWheelEvent.WHEEL_BLOCK_SCROLL ? height / cellHeight : e.getScrollAmount();
        double lines = e.getPreciseWheelRotation() * amount;
        if (!Double.isFinite(lines)) return;
        e.consume();
        remainder += lines;
        int rows = (int) remainder;
        remainder %= 1;
        if (rows == 0) return;
        if (track) {
            int count = (int) Math.min(256, Math.abs((long) rows));
            report(e, MouseAction.PRESS, rows < 0 ? 4 : 5, count);
        } else {
            terminal.scrollback().scrollBy(rows);
            view.repaint();
        }
    }

    private static int modifiers(MouseEvent e) {
        return (e.isShiftDown() ? TerminalInput.SHIFT : 0) | (e.isControlDown() ? TerminalInput.CTRL : 0)
                | (e.isAltDown() ? TerminalInput.ALT : 0) | (e.isMetaDown() ? TerminalInput.SUPER : 0);
    }

    private boolean report(MouseEvent e, MouseAction action, int button, int count) {
        int id = switch (button) {
            case BUTTON2 -> 3; // Ghostty numbers right before middle
            case BUTTON3 -> 2;
            default -> button;
        };
        var bytes = terminal.input().encodeMouse(new TerminalInput.MouseEvent(action, id, modifiers(e), x(e), y(e)));
        e.consume();
        // Compare encoded reports, not cells: SGR pixel tracking preserves sub-cell moves.
        if (action == MouseAction.MOTION && Arrays.equals(lastMotion, bytes)) return false;
        lastMotion = action == MouseAction.MOTION ? bytes.clone() : null;
        if (bytes.length == 0) return false;
        if (count > 1) {
            var burst = new byte[bytes.length * count];
            for (int i = 0; i < burst.length; i += bytes.length)
                System.arraycopy(bytes, 0, burst, i, bytes.length);
            bytes = burst;
        }
        send.write(bytes);
        return true;
    }
}
