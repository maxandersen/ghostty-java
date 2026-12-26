package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.Screen;
import dk.xam.ghostty.vt.TerminalMode;

/** Destination of a vertical scroll gesture. Mouse tracking takes priority over DEC 1007. */
public enum WheelTarget {
    HISTORY, MOUSE, CURSOR_KEYS;

    private static final TerminalMode ALTERNATE_SCROLL = TerminalMode.dec(1007);

    public static WheelTarget resolve(GhosttyTerminal terminal, boolean forceHistory) {
        if (forceHistory) return HISTORY;
        if (terminal.mouseTracking()) return MOUSE;
        return terminal.activeScreen() == Screen.ALTERNATE && terminal.mode(ALTERNATE_SCROLL)
                ? CURSOR_KEYS : HISTORY;
    }
}
