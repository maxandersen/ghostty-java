package dk.xam.ghostty.vt;

import dk.xam.ghostty.vt.ffm.generated.GhosttyVt;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import static java.lang.foreign.ValueLayout.JAVA_SHORT;
import static org.junit.jupiter.api.Assertions.*;

class LifecycleTest {

    @Test
    void invalidDimensionsRejectedBeforeNative() {
        assertThrows(IllegalArgumentException.class, () -> GhosttyTerminal.create(0, 24));
        assertThrows(IllegalArgumentException.class, () -> GhosttyTerminal.create(80, 0));
        assertThrows(IllegalArgumentException.class, () -> GhosttyTerminal.create(70000, 24));
        assertThrows(IllegalArgumentException.class, () -> GhosttyTerminal.create(-1, 24));
        try (GhosttyTerminal t = GhosttyTerminal.create(10, 10)) {
            assertThrows(IllegalArgumentException.class, () -> t.resize(0, 5));
            assertThrows(IllegalArgumentException.class, () -> t.resize(5, 65536));
            assertThrows(IllegalArgumentException.class, () -> t.resize(5, 5, -1, 0));
        }
    }

    @Test
    void invalidBufferRanges() {
        try (GhosttyTerminal t = GhosttyTerminal.create(10, 10)) {
            byte[] b = new byte[4];
            assertThrows(IndexOutOfBoundsException.class, () -> t.write(b, -1, 2));
            assertThrows(IndexOutOfBoundsException.class, () -> t.write(b, 2, 3));
            assertThrows(NullPointerException.class, () -> t.write((byte[]) null));
            t.write(b, 4, 0); // empty is fine
        }
    }

    @Test
    void closeIsIdempotentAndLaterCallsFail() {
        GhosttyTerminal t = GhosttyTerminal.create(10, 10);
        RenderState rs = t.createRenderState();
        t.write("x");
        rs.update();
        TerminalRow row = rs.row(0);
        t.close();
        t.close();
        assertTrue(t.isClosed());
        assertTrue(rs.isClosed(), "terminal close closes its render states");
        assertThrows(IllegalStateException.class, () -> t.write("y"));
        assertThrows(IllegalStateException.class, () -> t.resize(5, 5));
        assertThrows(IllegalStateException.class, t::columns);
        assertThrows(IllegalStateException.class, t::title);
        assertThrows(IllegalStateException.class, t::createRenderState);
        assertThrows(IllegalStateException.class, () -> t.withNativeHandle(h -> {}));
        assertThrows(IllegalStateException.class, () -> t.withLock(() -> 1));
        assertThrows(IllegalStateException.class, rs::update);
        assertThrows(StaleViewException.class, row::text);
        rs.close(); // still idempotent
    }

    @Test
    void compoundOperationsKeepTheTerminalLockedAcrossNestedCalls() throws Exception {
        try (var t = GhosttyTerminal.create(10, 3)) {
            var writer = Thread.ofVirtual().unstarted(() -> t.write("x"));
            long revision = t.gridRevision;
            int column = t.withLock(() -> {
                writer.start();
                long deadline = System.nanoTime() + 5_000_000_000L;
                while (!t.lock.hasQueuedThread(writer) && writer.isAlive() && System.nanoTime() < deadline)
                    Thread.yield();
                assertTrue(t.lock.hasQueuedThread(writer));
                assertEquals(10, t.columns());
                assertEquals(revision, t.gridRevision);
                return t.cursorX();
            });
            assertEquals(0, column);
            assertTrue(writer.join(java.time.Duration.ofSeconds(5)));
            assertEquals(1, t.cursorX());
            assertThrows(IllegalArgumentException.class, () -> t.withLock(() -> {
                throw new IllegalArgumentException();
            }));
            assertFalse(t.lock.isHeldByCurrentThread());
        }
    }

    @Test
    void selectionRepaintsEveryAttachedViewInEitherCaptureOrder() {
        try (var t = GhosttyTerminal.create(20, 5); var a = t.createRenderState(); var b = t.createRenderState()) {
            t.write("hello");
            a.update();
            b.update();
            a.clean();
            b.clean();
            t.selection().start(0, 0, Selection.Unit.CELL);
            t.selection().extendTo(3, 0);
            for (var view : java.util.List.of(a, b)) {
                view.update();
                assertTrue(view.row(0).dirty());
                assertTrue(view.row(0).cell(2).selected());
                view.clean();
            }
            t.selection().clear();
            for (var view : java.util.List.of(b, a)) {
                view.update();
                assertTrue(view.row(0).dirty());
                assertFalse(view.row(0).cell(2).selected());
                view.clean();
                view.update();
                assertEquals(RenderDamage.NONE, view.damage());
            }
        }
    }

    @Test
    void attachedViewsCannotConsumeEachOthersChanges() {
        try (var t = GhosttyTerminal.create(20, 5); var a = t.createRenderState()) {
            a.update();
            try (var b = t.createRenderState()) {
                b.update();
                t.write("first\r\n");
                a.update();
                a.clean();
                b.update();
                assertEquals("first", b.row(0).text());
                b.clean();
                t.write("second\r\n");
                b.update();
            }
            a.update();
            assertEquals("second", a.row(1).text());
            a.clean();
            a.update();
            assertEquals(RenderDamage.NONE, a.damage());
            try (var reopened = t.createRenderState()) {
                reopened.update();
                assertEquals("second", reopened.row(1).text());
            }
        }
    }

    @Test
    void renderStateCloseIndependentOfTerminal() {
        try (GhosttyTerminal t = GhosttyTerminal.create(10, 10)) {
            RenderState a = t.createRenderState();
            RenderState b = t.createRenderState();
            a.close();
            t.write("ok");
            b.update();
            assertEquals("ok", b.row(0).text());
            assertThrows(IllegalStateException.class, a::update);
        }
    }

    @Test
    void staleViewsAfterUpdate() {
        try (GhosttyTerminal t = GhosttyTerminal.create(10, 3); RenderState rs = t.createRenderState()) {
            t.write("one");
            rs.update();
            TerminalRow row = rs.row(0);
            assertEquals("one", row.text());
            rs.update();
            assertThrows(StaleViewException.class, row::text);
            assertThrows(StaleViewException.class, () -> row.cell(0));
            assertThrows(StaleViewException.class, row::dirty);
            assertEquals("one", rs.row(0).text());
            // Updating from inside a visitor invalidates the current row: detected.
            assertThrows(StaleViewException.class, () -> rs.forEachRow(r -> rs.update()));
        }
    }

    @Test
    void readingBeforeUpdateFails() {
        try (GhosttyTerminal t = GhosttyTerminal.create(10, 3); RenderState rs = t.createRenderState()) {
            assertThrows(IllegalStateException.class, () -> rs.row(0));
            rs.update();
            assertThrows(IndexOutOfBoundsException.class, () -> rs.row(3));
            assertThrows(IndexOutOfBoundsException.class, () -> rs.row(0).cell(10));
        }
    }

    @Test
    void ownedValuesSurviveUpdatesAndClose() {
        TerminalCell cell;
        String text;
        try (GhosttyTerminal t = GhosttyTerminal.create(10, 3); RenderState rs = t.createRenderState()) {
            t.write("\u001b[1mB");
            rs.update();
            cell = rs.row(0).cell(0);
            text = rs.row(0).text();
        }
        assertEquals("B", cell.text());
        assertTrue(cell.style().bold());
        assertEquals("B", text);
    }

    @Test
    void resizeAndGeometry() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24); RenderState rs = t.createRenderState()) {
            assertEquals(80, t.columns());
            assertEquals(24, t.rows());
            t.resize(40, 10);
            assertEquals(40, t.columns());
            assertEquals(10, t.rows());
            rs.update();
            assertEquals(40, rs.columns());
            assertEquals(10, rs.rows());
            assertEquals(RenderDamage.FULL, rs.damage());
        }
    }

    @Test
    void resizeReflowsPrimaryScreen() {
        try (GhosttyTerminal t = GhosttyTerminal.create(20, 5); RenderState rs = t.createRenderState()) {
            t.write("abcdefghijklmnop");
            t.resize(8, 5);
            rs.update();
            assertEquals("abcdefgh", rs.row(0).text());
            assertEquals("ijklmnop", rs.row(1).text());
            t.resize(20, 5);
            rs.update();
            assertEquals("abcdefghijklmnop", rs.row(0).text());
        }
    }

    @Test
    void nativeErrorsBecomeGhosttyExceptions() {
        try (GhosttyTerminal t = GhosttyTerminal.create(10, 3)) {
            GhosttyException e = assertThrows(GhosttyException.class, () -> t.mode(TerminalMode.dec(31999)));
            assertEquals(GhosttyResult.INVALID_VALUE, e.result());
            assertEquals(-2, e.code());
            assertTrue(e.getMessage().contains("MODE"), e.getMessage());
            assertThrows(IndexOutOfBoundsException.class, () -> t.hyperlinkAt(50, 0));
        }
        assertEquals(GhosttyResult.UNKNOWN, GhosttyResult.of(-99));
    }

    @Test
    void scopedNativeHandleWithRawBindings() {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24)) {
            t.write("12345");
            int[] x = new int[1];
            t.withNativeHandle(h -> {
                try (Arena a = Arena.ofConfined()) {
                    MemorySegment out = a.allocate(JAVA_SHORT);
                    assertEquals(GhosttyVt.GHOSTTY_SUCCESS(),
                            GhosttyVt.ghostty_terminal_get(h, GhosttyVt.GHOSTTY_TERMINAL_DATA_CURSOR_X(), out));
                    x[0] = out.get(JAVA_SHORT, 0);
                }
            });
            assertEquals(5, x[0]);
        }
    }

    @Test
    void handOffBetweenThreads() throws Exception {
        try (GhosttyTerminal t = GhosttyTerminal.create(80, 24); RenderState rs = t.createRenderState()) {
            Thread w = Thread.ofPlatform().start(() -> {
                for (int i = 0; i < 1000; i++) t.write("x");
            });
            for (int i = 0; i < 200; i++) {
                rs.update();
                rs.row(0).text();
            }
            w.join();
            rs.update();
            assertEquals(1000, rs.row(0).text().length() + rs.row(1).text().length()
                    + rs.row(2).text().length() + rs.row(3).text().length() + rs.row(4).text().length()
                    + rs.row(5).text().length() + rs.row(6).text().length() + rs.row(7).text().length()
                    + rs.row(8).text().length() + rs.row(9).text().length() + rs.row(10).text().length()
                    + rs.row(11).text().length() + rs.row(12).text().length());
        }
    }
}
