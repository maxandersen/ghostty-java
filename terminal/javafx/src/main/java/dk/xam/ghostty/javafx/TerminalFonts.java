package dk.xam.ghostty.javafx;

import dk.xam.ghostty.vt.CellStyle;
import javafx.scene.text.Font;
import javafx.scene.text.FontPosture;
import javafx.scene.text.FontWeight;

import java.util.List;
import java.util.Objects;

/** The four terminal faces at one zoom level. Only the regular face sets grid metrics. */
public record TerminalFonts(Font regular, Font bold, Font italic, Font boldItalic) {
    public static final int DEFAULT_SIZE = 15;

    public TerminalFonts {
        Objects.requireNonNull(regular);
        Objects.requireNonNull(bold);
        Objects.requireNonNull(italic);
        Objects.requireNonNull(boldItalic);
    }

    /** Prefer installed coding fonts, then platform monospace faces. No fonts are downloaded. */
    public static TerminalFonts defaults(double size) {
        var installed = Font.getFamilies();
        for (String family : List.of("JetBrainsMono Nerd Font Mono", "JetBrainsMono NFM",
                "JetBrains Mono", "SF Mono", "Menlo", "Cascadia Mono", "Consolas",
                "DejaVu Sans Mono", "Liberation Mono")) {
            if (installed.contains(family)) {
                var names = Font.getFontNames(family);
                for (String name : names) {
                    if (name.endsWith(" Regular")) return of(new Font(name, size));
                }
                return of(Font.font(family, size));
            }
        }
        return of(Font.font("Monospaced", size));
    }

    /** Resolve siblings of a host-selected face, preserving it when a style is missing. */
    public static TerminalFonts of(Font regular) {
        var bold = variant(regular, "Bold", FontWeight.BOLD, FontPosture.REGULAR, regular);
        var italic = variant(regular, "Italic", FontWeight.NORMAL, FontPosture.ITALIC, regular);
        var both = variant(regular, "Bold Italic", FontWeight.BOLD, FontPosture.ITALIC,
                bold.equals(regular) ? italic : bold);
        return new TerminalFonts(regular, bold, italic, both);
    }

    private static Font variant(Font regular, String style, FontWeight weight, FontPosture posture, Font fallback) {
        // JavaFX can report a family alias it cannot look up again (e.g. JetBrainsMono NFM).
        String name = regular.getFamily() + " " + style;
        var exact = new Font(name, regular.getSize());
        if (exact.getName().equalsIgnoreCase(name)) return exact;
        var match = Font.font(regular.getFamily(), weight, posture, regular.getSize());
        return match.getFamily().equalsIgnoreCase(regular.getFamily()) && !match.equals(regular) ? match : fallback;
    }

    Font forStyle(int flags) {
        return switch (flags & (CellStyle.BOLD | CellStyle.ITALIC)) {
            case CellStyle.BOLD -> bold;
            case CellStyle.ITALIC -> italic;
            case CellStyle.BOLD | CellStyle.ITALIC -> boldItalic;
            default -> regular;
        };
    }
}
