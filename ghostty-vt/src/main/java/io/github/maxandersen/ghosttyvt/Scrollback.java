package io.github.maxandersen.ghosttyvt;

import io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyTerminalScrollViewport;
import io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyTerminalScrollViewportValue;
import io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyTerminalScrollbar;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import static io.github.maxandersen.ghosttyvt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Scrollback viewing. Nothing is copied to Java: scroll the native viewport, then
 * {@link RenderState#update()} captures whatever is visible. There is no native change
 * notification for scroll state; poll {@link #scrollbar()} per frame and diff it.
 */
public final class Scrollback {
    private final GhosttyTerminal t;

    Scrollback(GhosttyTerminal t) {
        this.t = t;
    }

    public void scrollToTop() { scroll(GHOSTTY_TERMINAL_SCROLL_VIEWPORT_TOP(), 0); }

    /** Back to the active area (where new output appears). */
    public void scrollToBottom() { scroll(GHOSTTY_TERMINAL_SCROLL_VIEWPORT_BOTTOM(), 0); }

    /** Scroll by rows; negative is up (towards older output). */
    public void scrollBy(long deltaRows) { scroll(GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA(), deltaRows); }

    /** Put {@code row} (0 = oldest scrollback row) at the top of the viewport. */
    public void scrollToRow(long row) {
        if (row < 0) throw new IllegalArgumentException("row < 0");
        scroll(GHOSTTY_TERMINAL_SCROLL_VIEWPORT_ROW(), row);
    }

    /** Jump by shell prompts (OSC 133 marks); negative is up. */
    public void scrollByPrompts(long delta) { scroll(GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA_PROMPT(), delta); }

    private void scroll(int tag, long value) {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment sv = GhosttyTerminalScrollViewport.allocate(a);
            GhosttyTerminalScrollViewport.tag(sv, tag);
            MemorySegment v = GhosttyTerminalScrollViewport.value(sv);
            if (tag == GHOSTTY_TERMINAL_SCROLL_VIEWPORT_ROW()) GhosttyTerminalScrollViewportValue.row(v, value);
            else if (tag == GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA()) GhosttyTerminalScrollViewportValue.delta(v, value);
            else if (tag == GHOSTTY_TERMINAL_SCROLL_VIEWPORT_DELTA_PROMPT()) GhosttyTerminalScrollViewportValue.delta_prompt(v, value);
            GhosttyException.check(ghostty_terminal_scroll_viewport(t.handle(), sv), "ghostty_terminal_scroll_viewport");
        } finally {
            t.exit();
        }
    }

    public Scrollbar scrollbar() {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment s = GhosttyTerminalScrollbar.allocate(a);
            io.github.maxandersen.ghosttyvt.GhosttyTerminal.check(ghostty_terminal_get(t.handle(), GHOSTTY_TERMINAL_DATA_SCROLLBAR(), s), "SCROLLBAR");
            return new Scrollbar(GhosttyTerminalScrollbar.total(s), GhosttyTerminalScrollbar.offset(s),
                    GhosttyTerminalScrollbar.len(s));
        } finally {
            t.exit();
        }
    }

    /** Whether the viewport shows the active area (not scrolled back). */
    public boolean viewportAtBottom() {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment b = a.allocate(C_BOOL);
            io.github.maxandersen.ghosttyvt.GhosttyTerminal.check(ghostty_terminal_get(t.handle(), GHOSTTY_TERMINAL_DATA_VIEWPORT_ACTIVE(), b), "VIEWPORT_ACTIVE");
            return b.get(C_BOOL, 0);
        } finally {
            t.exit();
        }
    }

    /** Rows of history above the active area. */
    public long scrollbackRows() { return t.getU64(GHOSTTY_TERMINAL_DATA_SCROLLBACK_ROWS(), "SCROLLBACK_ROWS"); }

    /** Scrollback + active rows. */
    public long totalRows() { return t.getU64(GHOSTTY_TERMINAL_DATA_TOTAL_ROWS(), "TOTAL_ROWS"); }

    /** Limit history by line count ({@code GHOSTTY_TERMINAL_OPT_SCROLLBACK_MAX_LINES}); -1 removes the limit. */
    public void setMaxLines(long lines) {
        t.enter();
        try (Arena a = Arena.ofConfined()) {
            MemorySegment v = a.allocate(JAVA_LONG);
            v.set(JAVA_LONG, 0, lines < 0 ? -1L /* SIZE_MAX */ : lines);
            GhosttyException.check(ghostty_terminal_set(t.handle(), GHOSTTY_TERMINAL_OPT_SCROLLBACK_MAX_LINES(), v),
                    "ghostty_terminal_set(SCROLLBACK_MAX_LINES)");
        } finally {
            t.exit();
        }
    }
}
