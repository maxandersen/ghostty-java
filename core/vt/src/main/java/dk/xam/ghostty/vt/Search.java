package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttySelection;
import dk.xam.ghostty.vt.ffm.generated.GhosttyString;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import static dk.xam.ghostty.vt.GhosttyException.check;
import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Synchronous search of the active screen and scrollback. Navigation scrolls as needed
 * and replaces the terminal's ordinary selection on success. A miss leaves it alone.
 */
public final class Search {
    private final GhosttyTerminal t;
    private final GhosttyTerminal.NativeState state;

    Search(GhosttyTerminal terminal, GhosttyTerminal.NativeState state) {
        t = terminal;
        this.state = state;
    }

    /**
     * Count UTF-8 matches, ignoring ASCII case. Repeat to refresh after writes without
     * losing the search position. An empty needle clears the search. Holds the terminal
     * lock for the entire scan, which can take time with large scrollback.
     */
    public long find(String needle) {
        t.enterMutating("find");
        try (var a = Arena.ofConfined()) {
            var bytes = a.allocateFrom(needle);
            var value = GhosttyString.allocate(a);
            GhosttyString.ptr(value, bytes);
            GhosttyString.len(value, bytes.byteSize() - 1);
            if (state.search.equals(MemorySegment.NULL)) {
                var out = a.allocate(C_POINTER);
                check(ghostty_search_new(MemorySegment.NULL, out, t.handle()), "ghostty_search_new");
                state.search = out.get(C_POINTER, 0);
            }
            check(ghostty_search_set(state.search, GHOSTTY_SEARCH_OPT_NEEDLE(), value), "ghostty_search_set(NEEDLE)");
            check(ghostty_search_run(state.search), "ghostty_search_run");
            var count = a.allocate(JAVA_LONG);
            check(ghostty_search_get(state.search, GHOSTTY_SEARCH_DATA_TOTAL_MATCHES(), count), "ghostty_search_get(TOTAL_MATCHES)");
            return count.get(JAVA_LONG, 0);
        } finally { t.exit(); }
    }

    /** Select toward older content, wrapping. Returns the newest-first zero-based index or -1. */
    public long next() { return select(true); }

    /** Select toward newer content, wrapping. Returns the newest-first zero-based index or -1. */
    public long previous() { return select(false); }

    private long select(boolean next) {
        t.enterMutating(next ? "next" : "previous");
        try (var a = Arena.ofConfined()) {
            var search = state.search;
            if (search.equals(MemorySegment.NULL)) return -1;
            int r = next ? ghostty_search_select_next(search) : ghostty_search_select_prev(search);
            if (r == GHOSTTY_NO_VALUE()) return -1;
            check(r, next ? "ghostty_search_select_next" : "ghostty_search_select_prev");
            var index = a.allocate(JAVA_LONG);
            check(ghostty_search_get(search, GHOSTTY_SEARCH_DATA_SELECTED_INDEX(), index), "ghostty_search_get(SELECTED_INDEX)");
            var match = GhosttySelection.allocate(a);
            check(ghostty_search_get(search, GHOSTTY_SEARCH_DATA_SELECTED_MATCH(), match), "ghostty_search_get(SELECTED_MATCH)");
            check(ghostty_terminal_set(t.handle(), GHOSTTY_TERMINAL_OPT_SELECTION(), match), "ghostty_terminal_set(SELECTION)");
            return index.get(JAVA_LONG, 0);
        } finally { t.exit(); }
    }
}
