package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class TerminalThemeTest {
    @Test
    void loadsGhosttyTheme(@TempDir Path dir) throws IOException {
        Path file = Files.writeString(dir.resolve("Example"), """
                # Example theme
                foreground = #AaBbCc
                background=010203
                cursor-color = #000000
                selection-background = #121212
                palette = 0=#abcdef
                palette = 255 = 332211
                palette = 0=123456
                """);
        try (var terminal = GhosttyTerminal.create(40, 5); var state = terminal.createRenderState()) {
            TerminalTheme.load(file).applyTo(terminal);
            state.update();
            var colors = state.colors();
            assertEquals(0xaabbcc, colors.foreground());
            assertEquals(0x010203, colors.background());
            assertEquals(0, colors.cursor().orElseThrow());
            assertEquals(0x123456, colors.paletteColor(0));
            assertEquals(0x332211, colors.paletteColor(255));
        }
    }

    @Test
    void partialThemeMergesWithEachTerminal() {
        var theme = TerminalTheme.parse("foreground = 123456\npalette = 7=#987654");
        for (int base : new int[]{0xabcdef, 0x112233}) {
            try (var terminal = GhosttyTerminal.create(40, 5); var state = terminal.createRenderState()) {
                terminal.setDefaultColors(0, base);
                terminal.setDefaultCursorColor(base);
                int[] palette = new int[256];
                palette[8] = base;
                terminal.setDefaultPalette(palette);
                theme.applyTo(terminal);
                state.update();
                var colors = state.colors();
                assertEquals(0x123456, colors.foreground());
                assertEquals(base, colors.background());
                assertEquals(base, colors.cursor().orElseThrow());
                assertEquals(0x987654, colors.paletteColor(7));
                assertEquals(base, colors.paletteColor(8));
            }
        }
    }

    @Test
    void rejectsMalformedEntriesWithLineNumber() {
        for (String line : new String[]{"foreground", "foreground = #abc", "background = 12345678",
                "cursor-color = 00xx00", "palette = -1=000000", "palette = 256=ffffff",
                "palette = 3", "palette = 7=#12345g"}) {
            var error = assertThrows(IllegalArgumentException.class, () -> TerminalTheme.parse("# theme\n" + line), line);
            assertTrue(error.getMessage().contains("line 2"), error.getMessage());
        }
    }
}
