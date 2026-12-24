package dk.xam.ghostty.tamboui;

import dev.tamboui.tui.event.KeyModifiers;

/** An OSC 8 click. Coordinates are zero-based viewport cells, not outer screen coordinates.
 * Both the visible label and raw target come from the child and are untrusted. */
public record TerminalLink(String label, String target, int column, int row, KeyModifiers modifiers,
                           boolean truncated) {
    TerminalLink(dk.xam.ghostty.terminal.TerminalLink link, KeyModifiers modifiers) {
        this(link.label(), link.target(), link.column(), link.row(), modifiers, link.truncated());
    }
}
