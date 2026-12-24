//JAVA 25+
//DEPS dk.xam.ghostty:ghostty-vt-ffm:0.1.0-SNAPSHOT
//DEPS dk.xam.ghostty:ghostty-vt-natives:0.1.0-SNAPSHOT
//RUNTIME_OPTIONS --enable-native-access=ALL-UNNAMED

package examples;

import dk.xam.ghostty.vt.ffm.GhosttyLibrary;
import dk.xam.ghostty.vt.ffm.generated.GhosttyBuffer;
import dk.xam.ghostty.vt.ffm.generated.GhosttyString;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;

import static dk.xam.ghostty.vt.ffm.generated.GhosttyVt.*;
import static java.lang.foreign.ValueLayout.*;

/**
 * The same output as examples.AnsiStream's plain-text section, using only the generated
 * jextract bindings (no facade). Mirrors upstream example/c-vt-stream/src/main.c.
 */
public class RawFfm {
    static final String SAMPLE = "Hello, World!\r\n"
            + "\u001b[1;32mGreen Text\u001b[0m\r\n"
            + "\u001b[1;1HTop-left corner\r\n"
            + "\u001b[5B"
            + "Moved down!\r\n"
            + "\u001b[2K"
            + "New content \u001b[38;2;255;128;0mtruecolor\u001b[0m \u4e2d\u6587 e\u0301\r\n"
            + "Line A\r\nLine B\r\nLine C\r\n";

    public static void main(String[] args) {
        GhosttyLibrary.load(); // explicit load = readable diagnostics instead of ExceptionInInitializerError
        System.out.println("library: " + ghostty_version().getString(0));

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(C_POINTER);
            check(ghostty_terminal_new(MemorySegment.NULL, out, (short) 80, (short) 24), "terminal_new");
            MemorySegment terminal = out.get(C_POINTER, 0);

            byte[] bytes = SAMPLE.getBytes(StandardCharsets.UTF_8);
            ghostty_terminal_vt_write(terminal, arena.allocateFrom(JAVA_BYTE, bytes), bytes.length);

            // Read real native state values directly.
            MemorySegment u16 = arena.allocate(JAVA_SHORT);
            check(ghostty_terminal_get(terminal, GHOSTTY_TERMINAL_DATA_CURSOR_X(), u16), "CURSOR_X");
            int cx = u16.get(JAVA_SHORT, 0);
            check(ghostty_terminal_get(terminal, GHOSTTY_TERMINAL_DATA_CURSOR_Y(), u16), "CURSOR_Y");
            int cy = u16.get(JAVA_SHORT, 0);
            MemorySegment title = GhosttyString.allocate(arena);
            check(ghostty_terminal_get(terminal, GHOSTTY_TERMINAL_DATA_TITLE(), title), "TITLE");

            // Render state, row iterator and cells: created once, reused per frame.
            check(ghostty_render_state_new(MemorySegment.NULL, out), "render_state_new");
            MemorySegment state = out.get(C_POINTER, 0);
            MemorySegment rowIterRef = arena.allocate(C_POINTER);
            check(ghostty_render_state_row_iterator_new(MemorySegment.NULL, rowIterRef), "row_iterator_new");
            MemorySegment cellsRef = arena.allocate(C_POINTER);
            check(ghostty_render_state_row_cells_new(MemorySegment.NULL, cellsRef), "row_cells_new");

            check(ghostty_render_state_update(state, terminal), "update");
            // Pass a pointer *to* the iterator handle: the library fills the existing iterator.
            check(ghostty_render_state_get(state, GHOSTTY_RENDER_STATE_DATA_ROW_ITERATOR(), rowIterRef), "ROW_ITERATOR");
            MemorySegment rowIter = rowIterRef.get(C_POINTER, 0);
            MemorySegment cells = cellsRef.get(C_POINTER, 0);

            MemorySegment utf8 = arena.allocate(64);
            MemorySegment buf = GhosttyBuffer.allocate(arena);
            StringBuilder screen = new StringBuilder();
            while (ghostty_render_state_row_iterator_next(rowIter)) {
                check(ghostty_render_state_row_get(rowIter, GHOSTTY_RENDER_STATE_ROW_DATA_CELLS(), cellsRef), "CELLS");
                StringBuilder line = new StringBuilder();
                int keep = 0;
                while (ghostty_render_state_row_cells_next(cells)) {
                    GhosttyBuffer.ptr(buf, utf8);
                    GhosttyBuffer.cap(buf, utf8.byteSize());
                    check(ghostty_render_state_row_cells_get(cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_GRAPHEMES_UTF8(), buf), "UTF8");
                    long n = GhosttyBuffer.len(buf);
                    MemorySegment raw = arena.allocate(JAVA_LONG);
                    check(ghostty_render_state_row_cells_get(cells, GHOSTTY_RENDER_STATE_ROW_CELLS_DATA_RAW(), raw), "RAW");
                    MemorySegment wide = arena.allocate(JAVA_INT);
                    check(ghostty_cell_get(raw.get(JAVA_LONG, 0), GHOSTTY_CELL_DATA_WIDE(), wide), "WIDE");
                    if (wide.get(JAVA_INT, 0) == GHOSTTY_CELL_WIDE_SPACER_TAIL()
                            || wide.get(JAVA_INT, 0) == GHOSTTY_CELL_WIDE_SPACER_HEAD()) continue;
                    if (n == 0) {
                        line.append(' ');
                    } else {
                        line.append(new String(utf8.asSlice(0, n).toArray(JAVA_BYTE), StandardCharsets.UTF_8));
                        keep = line.length();
                    }
                }
                line.setLength(keep);
                screen.append(line).append('\n');
            }
            String text = screen.toString().replaceAll("\n+$", "\n");
            System.out.println("--- plain text (raw FFM) ---");
            System.out.print(text);
            System.out.println("cursor (ghostty_terminal_get): x=" + cx + " y=" + cy
                    + ", title length=" + GhosttyString.len(title));

            ghostty_render_state_row_cells_free(cells);
            ghostty_render_state_row_iterator_free(rowIter);
            ghostty_render_state_free(state);
            ghostty_terminal_free(terminal);
        }
    }

    static void check(int result, String what) {
        if (result != GHOSTTY_SUCCESS()) throw new IllegalStateException(what + " failed: " + result);
    }
}
