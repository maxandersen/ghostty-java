package dk.xam.ghostty.vt;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SearchTest {
    @Test
    void navigatesAndSelectsAcrossScrollback() {
        try (var t = GhosttyTerminal.create(20, 3)) {
            t.write("CAFé\r\n1\r\n2\r\n3\r\ncafé");
            var search = t.search();
            assertEquals(2, search.find("café"));
            assertEquals(0, search.next());
            assertEquals("café", t.selection().text());
            assertEquals(1, search.next());
            assertFalse(t.scrollback().viewportAtBottom());
            assertEquals("CAFé", t.selection().text());
            assertEquals(0, search.next());
            assertEquals(1, search.previous());
            assertEquals("CAFé", t.selection().text());
        }
    }

    @Test
    void refreshesClearsAndClosesWithTerminal() {
        Search search;
        try (var t = GhosttyTerminal.create(20, 3)) {
            search = t.search();
            assertEquals(-1, search.next());
            assertEquals(0, search.find("item"));
            assertEquals(-1, search.previous());
            t.write("item");
            assertEquals(1, search.find("item"));
            assertEquals(0, search.next());
            assertEquals(0, search.find(""));
            assertEquals(-1, search.next());
            assertEquals("item", t.selection().text());
        }
        assertThrows(IllegalStateException.class, search::next);
        assertThrows(IllegalStateException.class, () -> search.find("item"));
    }
}
