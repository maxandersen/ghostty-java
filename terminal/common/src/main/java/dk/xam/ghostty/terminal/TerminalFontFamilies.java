package dk.xam.ghostty.terminal;

import java.util.Collection;
import java.util.List;

/** Shared family preference. Each view supplies the families its toolkit can actually use. */
public final class TerminalFontFamilies {
    private TerminalFontFamilies() {}

    private static final List<String> PREFERRED = List.of(
            "JetBrainsMono Nerd Font Mono", "JetBrainsMono NFM",
            "JetBrains Mono", "SF Mono", "Menlo", "Cascadia Mono", "Consolas",
            "DejaVu Sans Mono", "Liberation Mono");

    public static String preferred(Collection<String> installed) {
        for (String family : PREFERRED) {
            if (installed.contains(family)) return family;
        }
        return "Monospaced";
    }
}
