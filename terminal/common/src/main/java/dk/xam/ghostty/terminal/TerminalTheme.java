package dk.xam.ghostty.terminal;

import dk.xam.ghostty.vt.GhosttyTerminal;
import dk.xam.ghostty.vt.RenderColors;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

public final class TerminalTheme {
    private final int foreground;
    private final int background;
    private final int cursor;
    private final Map<Integer, Integer> palette;

    private TerminalTheme(int foreground, int background, int cursor, Map<Integer, Integer> palette) {
        this.foreground = foreground;
        this.background = background;
        this.cursor = cursor;
        this.palette = Map.copyOf(palette);
    }

    public static TerminalTheme load(Path path) throws IOException {
        return parse(Files.readString(path));
    }

    public static TerminalTheme parse(String text) {
        int foreground = -1, background = -1, cursor = -1;
        var palette = new HashMap<Integer, Integer>();
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int equals = line.indexOf('=');
            if (equals <= 0) throw new IllegalArgumentException("Expected key = value at line " + (i + 1));
            String key = line.substring(0, equals).strip();
            String value = line.substring(equals + 1).strip();
            try {
                switch (key) {
                    case "foreground" -> foreground = rgb(value);
                    case "background" -> background = rgb(value);
                    case "cursor-color" -> cursor = rgb(value);
                    case "palette" -> {
                        String[] entry = value.split("=", 2);
                        if (entry.length != 2 || !entry[0].strip().matches("[0-9]{1,3}")) {
                            throw new IllegalArgumentException("Expected index = RGB");
                        }
                        int index = Integer.parseInt(entry[0].strip());
                        if (index > 255) throw new IllegalArgumentException("Palette index must be 0–255");
                        palette.put(index, rgb(entry[1].strip()));
                    }
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(key + " at line " + (i + 1) + ": " + ex.getMessage(), ex);
            }
        }
        return new TerminalTheme(foreground, background, cursor, palette);
    }

    private static int rgb(String value) {
        if (!value.matches("#?[0-9a-fA-F]{6}")) throw new IllegalArgumentException("Expected RRGGBB or #RRGGBB");
        return Integer.parseInt(value, value.length() - 6, value.length(), 16);
    }

    public void applyTo(GhosttyTerminal terminal) {
        // The setters replace whole groups. Fill missing entries from the active colors (including OSC overrides).
        RenderColors current = null;
        if ((foreground == -1) != (background == -1) || (!palette.isEmpty() && palette.size() < 256)) {
            try (var state = terminal.createRenderState()) {
                state.update();
                current = state.colors();
            }
        }
        if (foreground != -1 || background != -1) {
            terminal.setDefaultColors(foreground == -1 ? current.foreground() : foreground,
                    background == -1 ? current.background() : background);
        }
        if (cursor != -1) terminal.setDefaultCursorColor(cursor);
        if (!palette.isEmpty()) {
            int[] colors = current == null ? new int[256] : current.palette();
            palette.forEach((index, rgb) -> colors[index] = rgb);
            terminal.setDefaultPalette(colors);
        }
    }
}
